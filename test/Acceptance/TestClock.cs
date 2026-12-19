using System.Collections.Concurrent;
// 固定时钟与事件观察器仅由隔离测试宿主引用
internal sealed class TestClock : Clock
{
    internal DateTime At = new(2031, 12, 1, 1, 0, 0, DateTimeKind.Utc);
    internal override DateTime Now => At;
    internal readonly ConcurrentQueue<object> Punches = new();
    internal readonly ConcurrentQueue<object> Changes = new();
    internal override void Changed(long employeeId, DateOnly workDate, bool punch) =>
        (punch ? Punches : Changes).Enqueue(new { employeeId, workDate });
}
