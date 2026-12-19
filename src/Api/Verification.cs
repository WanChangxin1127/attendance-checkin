using System.Net.Http.Headers;

internal class Verification(IHttpClientFactory http, ILogger<Verification> log, IHostEnvironment environment) : IDisposable
{
    private readonly Lazy<Matcher> matcher = new(() => new Matcher(Env("FACE_MODELS")));
    private readonly Lazy<Liveness> live = new(() => new Liveness(Env("FACE_MODELS")));
    private readonly SemaphoreSlim gate = new(1, 1);
    internal bool Mock => Env("FACE_MODE") == "mock" && environment.IsDevelopment();
    internal virtual bool Enabled => State != "disabled";
    internal string State { get; private set; } = "disabled";
    internal void Warmup()
    {
        if (Mock) { State = "mock"; return; }
        if (Env("FACE_MODE", "disabled") == "disabled") return;
        if (Env("FACE_MODE") != "sdk") throw new InvalidOperationException("Use disabled, sdk, or mock in Development only.");
        try
        {
            if (!Directory.Exists(Env("FACE_MODELS"))) throw new DirectoryNotFoundException();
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
    internal virtual async Task<double?> FaceAsync(long employee, byte[] reference, byte[] capture, CancellationToken ct)
    {
        if (Mock) return 0.93;
        if (State != "ready" || !await gate.WaitAsync(0, ct)) return null;
        // 超时时调用者先清空自己的缓冲，原生推理持有独立副本直至工作线程退出
        var known = reference.ToArray();
        var current = capture.ToArray();
        var task = Task.Run(() =>
        {
            try { return matcher.Value.Score(known, current, live.Value.Passes) ?? -1; }
            catch (Exception ex)
            {
                log.LogWarning("Face verification unavailable: {Cause}", ex.GetType().Name);
                return (double?)null;
            }
            finally
            {
                CryptographicOperations.ZeroMemory(known);
                CryptographicOperations.ZeroMemory(current);
                gate.Release();
            }
        });
        try { return await task.WaitAsync(TimeSpan.FromSeconds(2.5), ct); }
        catch (TimeoutException) { log.LogWarning("Face inference timed out"); return null; }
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
