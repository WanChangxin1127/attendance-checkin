internal class Clock
{
    internal virtual DateTime Now => DateTimeOffset.FromUnixTimeMilliseconds(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()).UtcDateTime;
    internal DateOnly Today => DateOnly.FromDateTime(Now.Local());
    internal virtual void Changed(long employeeId, DateOnly workDate, bool punch) { }
}
