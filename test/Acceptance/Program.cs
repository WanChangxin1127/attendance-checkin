using System.Diagnostics;
using System.Text.RegularExpressions;
using MySqlConnector;
using static System.Environment;
using static Guard;

if (!Punches.InsideFence(200, 200) || Punches.InsideFence(200.00001, 200))
    throw new InvalidOperationException("Incorrect fence boundary");
var key = Guid.NewGuid().ToString("N");
var database = Env("N6_DATABASE");
var demo = Env("N7_CLOCK") == "local-demo";
if (!Regex.IsMatch(database, "^attendance_n6_[a-z0-9]+$") || Env("DB_HOST") != "127.0.0.1")
    throw new InvalidOperationException("Use an isolated loopback database.");
SetEnvironmentVariable("DB_NAME", database);
SetEnvironmentVariable("DB_INIT", "always");
SetEnvironmentVariable("BIND_ADDRESS", "127.0.0.1");
SetEnvironmentVariable("PORT", "0");
var clock = new TestClock();
var app = HostSetup.Create([], services =>
{
    services.AddSingleton<Clock>(clock);
    if (!demo) services.AddSingleton<Verification, TestVerification>();
});
await using (var scope = app.Services.CreateAsyncScope())
{
    var conn = scope.ServiceProvider.GetRequiredService<MySqlConnection>();
    await conn.OpenAsync();
    await using var cmd = new MySqlCommand("select count(*) from information_schema.tables where table_schema=database()", conn);
    if (Convert.ToInt64(await cmd.ExecuteScalarAsync()) != 0) throw new InvalidOperationException("Test database is not empty.");
}
await HostSetup.InitializeAsync(app, default);
if (demo) clock.At = DateTime.UtcNow.AddHours(8).Date.AddHours(9).AddMinutes(12).Utc();
else app.MapPost("/n6", async (HttpContext ctx, MySqlConnection conn, Store db, Disposition d, Reports reports, string at, string job, CancellationToken ct) =>
{
    if (ctx.Request.Headers["X-Run"] != key) return Results.Unauthorized();
    clock.At = DateTime.Parse(at, System.Globalization.CultureInfo.InvariantCulture).Utc();
    await conn.OpenAsync(ct);
    if (job == "photo-clean") await app.Services.GetRequiredService<PhotoStore>().CleanupAsync(ct);
    if (job is "scan" or "due") await d.ScanAsync(job == "due", ct);
    if (job == "close")
    {
        await db.BeginAsync();
        await reports.RefreshAsync(new DateOnly(clock.Today.Year, clock.Today.Month, 1).AddMonths(-1));
        await db.CommitAsync();
    }
    return Results.Json(job == "changes" ? clock.Changes : clock.Punches);
});
await app.StartAsync();
try
{
    var info = new ProcessStartInfo("node", demo ? "test/n7/demo.cjs" : "test/n6/run.cjs") { UseShellExecute = false, WorkingDirectory = Path.GetFullPath("../../../../../", AppContext.BaseDirectory) };
    info.Environment["N6_BASE"] = app.Urls.Single();
    info.Environment["N6_KEY"] = key;
    using var child = Process.Start(info)!;
    await child.WaitForExitAsync();
    ExitCode = child.ExitCode;
}
finally { await app.StopAsync(); await app.DisposeAsync(); }
