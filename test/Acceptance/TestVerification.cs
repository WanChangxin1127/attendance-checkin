using System.Text.Json;
// 仅测试宿主可将合成分值传给回环模拟器
internal sealed class TestVerification(IHttpClientFactory factory, ILogger<Verification> log, IHostEnvironment env) : Verification(factory, log, env)
{
    internal override bool AllowProvider(Uri uri) => uri.IsLoopback && uri.Port == 19443;
    internal override bool Enabled => true;
    internal override async Task<double?> FaceAsync(long employee, byte[] reference, byte[] capture, CancellationToken ct)
    {
        using var client = Client();
        try
        {
            using var response = await client.PostAsJsonAsync("http://127.0.0.1:19443/face", new { employeeId = employee }, ct);
            var r = await response.Content.ReadFromJsonAsync<JsonElement>(ct);
            return r.GetProperty("livenessPassed").GetBoolean() ? r.GetProperty("score").GetDouble() : -1;
        }
        catch (TaskCanceledException) when (!ct.IsCancellationRequested) { return null; }
    }
}
