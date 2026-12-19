internal sealed class Scheduler(IServiceScopeFactory scopes, Clock clock, ILogger<Scheduler> log) : BackgroundService
{
    /// <summary>
    /// 按北京时间扫描当天和到期班次，每月首日生成上月报表
    /// </summary>
    /// <param name="stoppingToken">服务停止信号</param>
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromMinutes(1));
        DateOnly? scanned = null, closed = null;
        do
        {
            try
            {
                await using var scope = scopes.CreateAsyncScope();
                var sp = scope.ServiceProvider;
                await sp.GetRequiredService<MySqlConnection>().OpenAsync(stoppingToken);
                var d = sp.GetRequiredService<Disposition>();
                var now = clock.Now.Local();
                var today = clock.Today;
                await d.ScanAsync(true, stoppingToken);
                if (now.Hour >= 18 && scanned != today)
                {
                    await d.ScanAsync(false, stoppingToken);
                    scanned = today;
                }
                if (now.Day == 1 && now.TimeOfDay >= TimeSpan.FromMinutes(5) && closed != today)
                {
                    var db = sp.GetRequiredService<Store>();
                    await db.BeginAsync();
                    await sp.GetRequiredService<Reports>().RefreshAsync(today.AddMonths(-1));
                    await db.CommitAsync();
                    closed = today;
                }
            }
            catch (Exception e) when (!stoppingToken.IsCancellationRequested)
            {
                log.LogError("Scheduled calculation failed: {Cause} {Code}", e.GetType().Name, (e as MySqlException)?.Number);
            }
        } while (await timer.WaitForNextTickAsync(stoppingToken));
    }
}
