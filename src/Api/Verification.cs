using System.Net.Http.Headers;
using System.Text.RegularExpressions;

internal class Verification(IHttpClientFactory http, ILogger<Verification> log, IHostEnvironment environment) : IDisposable
{
    private readonly Lazy<Matcher> matcher = new(() => new Matcher(Env("FACE_MODELS")));
    private readonly Lazy<Liveness> live = new(() => new Liveness(Env("FACE_MODELS")));
    private readonly SemaphoreSlim gate = new(1, 1);
    internal bool Mock => Env("FACE_MODE") == "mock" && environment.IsDevelopment();
    internal string State { get; private set; } = "disabled";
    internal void Warmup()
    {
        if (Mock) { State = "mock"; return; }
        if (Env("FACE_MODE", "disabled") == "disabled") return;
        if (Env("FACE_MODE") != "sdk") throw new InvalidOperationException("Use disabled, sdk, or mock in Development only.");
        try
        {
            if (!Directory.Exists(Env("PHOTO_STORE")) || !Directory.Exists(Env("FACE_MODELS"))) throw new DirectoryNotFoundException();
            _ = live.Value;
            _ = matcher.Value;
            State = "ready";
        }
        catch (Exception ex)
        {
            State = "unavailable";
            log.LogWarning("Face initialization failed: {Cause}", ex.GetType().Name);
        }
    }
    internal virtual async Task<double?> FaceAsync(long employee, string photo, string capture, CancellationToken ct)
    {
        if (Mock) return 0.93;
        if (State != "ready") return null;
        Need(capture.Length is > 0 and <= 3000000);
        Need(Regex.IsMatch(photo, @"\A[A-Za-z0-9_-]{1,100}\z"), 403, 4003);
        if (!await gate.WaitAsync(0, ct)) return null;
        // 超时后等待原生调用自行结束再释放输入与信号量，避免并发使用同一实例
        var task = Task.Run(() => Match(employee, photo, capture));
        try { return await task.WaitAsync(TimeSpan.FromSeconds(2.5), ct); }
        catch (TimeoutException) { log.LogWarning("Face inference timed out"); return null; }
    }
    private double? Match(long employee, string photo, string capture)
    {
        byte[]? reference = null, current = null;
        try
        {
            var folder = new DirectoryInfo(Path.Combine(Env("PHOTO_STORE"), employee.ToString()));
            var file = new FileInfo(Path.Combine(folder.FullName, photo + ".img"));
            if (!folder.Exists || folder.LinkTarget != null || !file.Exists || file.LinkTarget != null || file.Length is <= 0 or > 2250000) return null;
            try { current = Convert.FromBase64String(capture); }
            catch (FormatException) { return -1; }
            reference = File.ReadAllBytes(file.FullName);
            return matcher.Value.Score(reference, current, live.Value.Passes) ?? -1;
        }
        catch (Exception ex)
        {
            log.LogWarning("Face verification unavailable: {Cause}", ex.GetType().Name);
            return null;
        }
        finally
        {
            if (current != null) CryptographicOperations.ZeroMemory(current);
            if (reference != null) CryptographicOperations.ZeroMemory(reference);
            gate.Release();
        }
    }
    internal HttpClient Client() => http.CreateClient("verification");
    internal virtual bool AllowProvider(Uri uri) => uri.Scheme == "https";
    private async Task<Row> CallAsync(string url, object body, string token, CancellationToken ct)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || !AllowProvider(uri)) return new();
        try
        {
            using var client = http.CreateClient("verification");
            using var request = new HttpRequestMessage(HttpMethod.Post, uri) { Content = JsonContent.Create(body) };
            if (token.Length > 0) request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
            using var response = await client.SendAsync(request, ct);
            if (response.IsSuccessStatusCode) return Row.Parse(await response.Content.ReadAsStringAsync(ct));
        }
        catch (Exception ex) when (!ct.IsCancellationRequested) { log.LogWarning("Provider unavailable: {Cause}", ex.GetType().Name); }
        return new();
    }
    internal virtual async Task<string> WifiAsync(long employeeId, string proof, CancellationToken ct)
    {
        Need(proof.Length is > 0 and < 4096, 422, 4007);
        var r = await CallAsync(Env("WIFI_PROVIDER"), new { proof, employeeId }, Env("WIFI_SECRET"), ct);
        Need(r.V("verified") is true, 422, 4007);
        var ssid = r.S("ssid");
        Need(ssid != "" && Env("WIFI_ALLOWLIST").Split(',', StringSplitOptions.TrimEntries).Contains(ssid), 403, 4008);
        return ssid;
    }
    internal async Task<string> ReminderAsync(string type, string detail, CancellationToken ct)
    {
        var r = await CallAsync(Env("REMINDER_URL"), new { type, detail }, Env("HUNYUAN_KEY"), ct);
        var message = r.S("message");
        return message.Length is > 0 and <= 350 ? message : $"请核对{detail}，如需更正可提交补卡申请。";
    }
    /// <summary>
    /// 在推理结束后释放模型资源
    /// </summary>
    public void Dispose()
    {
        gate.Wait();
        if (matcher.IsValueCreated) matcher.Value.Dispose();
        if (live.IsValueCreated) live.Value.Dispose();
        gate.Dispose();
    }
}
