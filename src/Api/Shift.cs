internal sealed record Shift(string Name, TimeSpan Start, TimeSpan End, TimeSpan? RestStart, TimeSpan? RestEnd, int? Late, int? Early)
{
    internal static Shift From(Row p)
    {
        TimeSpan? Time(string k) => p.V(k) == null ? null : TimeOnly.Parse(p.Text(k), CultureInfo.InvariantCulture).ToTimeSpan();
        int? Number(string k) => p.V(k) == null ? null : p.Int(k);
        var s = new Shift(p.Text("name"), Time("start") ?? throw new Fault(400, 9001), Time("end") ?? throw new Fault(400, 9001),
            Time("restStart"), Time("restEnd"), Number("late"), Number("early"));
        Need(s.Start != s.End && (s.RestStart == null) == (s.RestEnd == null) && s.Late is not < 0 && s.Early is not < 0);
        if (s.RestStart is TimeSpan from && s.RestEnd is TimeSpan to)
            Need(s.Offset(from) < s.Offset(to) && s.Offset(to) <= s.Offset(s.End));
        return s;
    }
    private TimeSpan Offset(TimeSpan t) => t < Start ? t + TimeSpan.FromDays(1) : t;
    internal DateTime At(DateOnly day, TimeSpan t) => day.ToDateTime(TimeOnly.MinValue) + Offset(t);
    internal DateTime Finish(DateOnly day) => At(day, End);
    internal int Worked(DateOnly day, DateTime? first, DateTime? last)
    {
        if (first == null || last == null || last <= first) return 0;
        var span = last.Value - first.Value;
        if (RestStart is TimeSpan a && RestEnd is TimeSpan b)
        {
            var from = At(day, a) > first ? At(day, a) : first.Value;
            var to = At(day, b) < last ? At(day, b) : last.Value;
            if (to > from) span -= to - from;
        }
        return (int)span.TotalMinutes;
    }
}
