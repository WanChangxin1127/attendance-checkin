internal sealed class Disposition(Store db, Clock clock, Schedule schedules, Organization org, Verification ai)
{
    internal async Task ScanAsync(bool due, CancellationToken ct)
    {
        var list = due ? await db.RowsAsync("""
            select s.employee_id,s.work_date from sched_schedule s join org_employee e on e.id=s.employee_id
            join disp_attendance_group g on g.id=coalesce(e.attendance_group_id,(select id from disp_attendance_group where is_default=1))
            left join disp_daily_statistics ds on ds.employee_id=s.employee_id and ds.work_date=s.work_date
            where s.status='ACTIVE' and s.settled_at is null and timestampadd(minute,
            coalesce(cast(ds.rule_snapshot->>'$.missing_punch_window_min' as signed),g.missing_punch_window_min),s.end_at_utc)<=@now
            order by s.end_at_utc limit 1000
            """, new { now = clock.Now }) :
            await db.RowsAsync("select employee_id,work_date from sched_schedule where work_date=@day and status='ACTIVE'", new { day = clock.Today });
        foreach (var r in list)
        {
            await db.BeginAsync();
            await CalculateAsync(r.Id("employee_id"), r.Date("work_date"), ct);
            await db.CommitAsync();
        }
    }

    internal async Task CalculateAsync(long emp, DateOnly day, CancellationToken ct)
    {
        var args = new { emp, day };
        var schedule = await db.OneAsync("select id,shift_snapshot from sched_schedule where employee_id=@emp and work_date=@day and status='ACTIVE' for update", args);
        if (!schedule.Found) return;
        var shift = Shift.From(Row.Parse(schedule.S("shift_snapshot")));
        var old = await db.OneAsync("select rule_snapshot from disp_daily_statistics where employee_id=@emp and work_date=@day", args);
        var rules = old.Found ? Row.Parse(old.S("rule_snapshot")) : await org.RulesAsync(emp);
        var snapshot = JsonSerializer.Serialize(rules);
        var start = shift.At(day, shift.Start);
        var finish = shift.Finish(day);
        var expired = clock.Now.Local() >= finish.AddMinutes(rules.Int("missing_punch_window_min"));
        // 保留原始记录，以最后一次批准的修正时间计算出勤
        var punches = new Dictionary<string, DateTime?>();
        foreach (var r in await db.RowsAsync("""
            select direction,check_time stamp,0 seq from chk_attendance_record where employee_id=@emp and work_date=@day and valid_direction is not null and is_demo=0
            union all select direction,target_time,id from disp_makeup_request where employee_id=@emp and work_date=@day and status='APPROVED' order by seq
            """, args)) punches[r.Text("direction")] = r.Time("stamp").Local();
        var first = punches.GetValueOrDefault("IN");
        var last = punches.GetValueOrDefault("OUT");
        HashSet<string> active = [];
        async Task IssueAsync(string type, string detail, string? dir = null)
        {
            active.Add(type);
            var fields = new { emp, day, type, detail, dir, snapshot };
            var added = await db.ExecAsync("""
                insert ignore into disp_attendance_exception(employee_id,work_date,type,detail,missing_direction,rule_snapshot)
                values(@emp,@day,@type,@detail,@dir,@snapshot)
                """, fields);
            if (added > 0)
            {
                var body = day.Iso() + " · " + await ai.ReminderAsync(type, detail, ct);
                await db.ExecAsync("insert ignore into disp_site_message(employee_id,exception_id,body,created_at) values(@emp,last_insert_id(),@body,utc_timestamp())", new { emp, body });
            }
            else await db.ExecAsync("""
                update disp_attendance_exception set detail=@detail,missing_direction=@dir,handled=0,handle_type='NONE'
                where employee_id=@emp and work_date=@day and type=@type and handle_type<>'WAIVED'
                """, fields);
        }
        if (first > start.AddMinutes(shift.Late ?? rules.Int("late_grace_min")))
            await IssueAsync("LATE", $"迟到 {(int)(first.Value - start).TotalMinutes} 分钟");
        if (last < finish.AddMinutes(-(shift.Early ?? rules.Int("early_leave_threshold_min"))))
            await IssueAsync("EARLY_LEAVE", $"早退 {(int)(finish - last.Value).TotalMinutes} 分钟");
        if (expired && punches.Count == 0) await IssueAsync("ABSENTEEISM", "旷工");
        if (expired && punches.Count == 1) await IssueAsync("MISSING_PUNCH", first == null ? "缺上班卡" : "缺下班卡", first == null ? "IN" : "OUT");
        foreach (var r in await db.RowsAsync("select id,type from disp_attendance_exception where employee_id=@emp and work_date=@day and handled=0", args))
            if (!active.Contains(r.Text("type"))) await db.ExecAsync("update disp_attendance_exception set handled=1,handle_type='RECOMPUTED' where id=@id", new { id = r.Id() });
        await db.ExecAsync("""
            insert into disp_daily_statistics(employee_id,work_date,result,work_minutes,work_days,rule_snapshot)
            values(@emp,@day,@result,@minutes,@days,@snapshot) on duplicate key update result=@result,work_minutes=@minutes,work_days=@days,revision=revision+1
            """, new { emp, day, result = active.Count == 0 ? "NORMAL" : "ABNORMAL", minutes = shift.Worked(day, first, last), days = punches.Count == 0 ? 0 : 1, snapshot });
        if (expired) await db.ExecAsync("update sched_schedule set settled_at=utc_timestamp() where id=@id", new { id = schedule.Id() });
        await DirtyAsync(day);
    }
    private Task<int> DirtyAsync(DateOnly day) => db.ExecAsync("update rep_monthly_report set need_recompute=1,revision=revision+1 where month=@month", new { month = day.Iso()[..7] });
    internal Task<List<Row>> ExceptionsAsync(Actor a, DateOnly start, long? dept, string? type)
    {
        if (dept != null) a.Approve(dept.Value, 5001);
        return db.RowsAsync($"""
            select x.*,e.name employee,(select max(q.status) from disp_makeup_request q where q.exception_id=x.id and q.status='PENDING') pending
            from disp_attendance_exception x join org_employee e on e.id=x.employee_id where {a.Scope} and x.work_date>=@start and x.work_date<@end
            and (@dept is null or e.department_id=@dept) and (@type is null or x.type=@type) order by x.work_date desc,x.id desc
            """, new { start, end = start.AddMonths(1), dept, type });
    }
    internal async Task<object> ApplyAsync(Actor a, Row p)
    {
        var day = p.Date();
        var emp = a.Id;
        var r = await db.OneAsync("""
            select * from disp_attendance_exception where employee_id=@emp and work_date=@day and handled=0 and (@key is null or id=@key) order by id limit 1 for update
            """, new { day, emp, key = p.Optional("exceptionId") });
        Need(r.Found, 404, 5001);
        var issue = r.Id();
        await CheckPendingAsync(issue);
        var direction = r.Text("type") switch { "LATE" => "IN", "EARLY_LEAVE" => "OUT", _ => r.V("missing_direction") ?? p.V("direction") ?? "IN" };
        Need(direction is "IN" or "OUT");
        var s = await schedules.FindAsync(emp, day);
        var raw = p.Text("targetTime");
        var local = raw.Contains('T') ? DateTime.ParseExact(raw, ["yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd'T'HH:mm:ss"], CultureInfo.InvariantCulture) : day.ToDateTime(TimeOnly.Parse(raw, CultureInfo.InvariantCulture));
        if (!raw.Contains('T') && s.End < s.Start && local.TimeOfDay < s.Start) local = local.AddDays(1);
        Need(DateOnly.FromDateTime(local) == day || local.Date == s.Finish(day).Date);
        var id = await db.InsertAsync("insert into disp_makeup_request(employee_id,work_date,exception_id,direction,target_time,reason) values(@emp,@day,@issue,@direction,@target,@reason)",
            new { emp, day, issue, direction, target = local.Utc(), reason = p.Text("reason") });
        return new { id };
    }
    private async Task CheckPendingAsync(long issue) => Need(!(await db.OneAsync("select id from disp_makeup_request where exception_id=@issue and status='PENDING'", new { issue })).Found, 409, 5002);
    internal async Task ApproveAsync(Actor a, long id, Row p, CancellationToken ct)
    {
        var approved = p.Bool("approved");
        var r = await db.OneAsync("select q.*,e.department_id from disp_makeup_request q join org_employee e on q.employee_id=e.id where q.id=@id and q.status='PENDING' for update", new { id });
        Need(r.Found, 409, 5006);
        a.Approve(r.Id("department_id"));
        await db.ExecAsync("update disp_makeup_request set approver_id=@by,status=@status,comment=@comment where id=@id",
            new { by = a.Id, status = approved ? "APPROVED" : "REJECTED", comment = p.S("comment"), id });
        if (!approved) return;
        Need(await db.ExecAsync("update disp_attendance_exception set handled=1,handle_type='MAKEUP_APPROVED',handled_by=@by where id=@issue and handled=0",
            new { by = a.Id, issue = r.Id("exception_id") }) == 1, 409, 5006);
        await CalculateAsync(r.Id("employee_id"), r.Date("work_date"), ct);
    }
    internal async Task WaiveAsync(Actor a, long id)
    {
        a.Hr();
        var r = await db.OneAsync("select work_date from disp_attendance_exception where id=@id and handled=0 for update", new { id });
        Need(r.Found, 409, 5006);
        await CheckPendingAsync(id);
        await db.ExecAsync("update disp_attendance_exception set handled=1,handle_type='WAIVED',handled_by=@by where id=@id", new { by = a.Id, id });
        await DirtyAsync(r.Date("work_date"));
    }
    internal Task<List<Row>> InboxAsync(long emp, int page, int size)
    {
        Need(page > 0 && size is > 0 and <= 100);
        return db.RowsAsync("select id,body,created_at createdAt,read_at readAt from disp_site_message where employee_id=@emp order by id desc limit @size offset @skip", new { emp, size, skip = (page - 1L) * size });
    }
}
