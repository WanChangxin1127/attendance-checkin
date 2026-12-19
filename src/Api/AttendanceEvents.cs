// 排班与打卡写入先提交。统计失败时保留原始事实，由后台扫描补偿
internal sealed class AttendanceEvents(Store db, Clock clock, IServiceProvider services, ILogger<AttendanceEvents> log)
{
    internal void Publish(long emp, DateOnly day, bool punch)
    {
        db.AfterCommit.Add(() => clock.Changed(emp, day, punch));
        if (!punch && day > clock.Today) return;
        db.RefreshAsync = async ct =>
        {
            try
            {
                await db.BeginAsync();
                await services.GetRequiredService<Disposition>().CalculateAsync(emp, day, ct);
                await db.CommitAsync();
            }
            catch (Exception e)
            {
                log.LogError("Daily calculation deferred for employee {Employee}, date {Day}: {Cause}", emp, day, e.GetType().Name);
            }
        };
    }
}
