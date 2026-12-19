internal sealed class Schedule(Store db, Clock clock, Cache cache, AttendanceEvents events)
{
    private async Task<Shift> TemplateAsync(long id)
    {
        var r = await db.OneAsync("""
            select name,start_time as `start`, end_time as `end`,break_start restStart,break_end restEnd,
            late_grace_min late,early_leave_threshold_min early from sched_shift_template where id=@id
            """, new { id });
        Need(r.Found);
        return Shift.From(r);
    }

    internal async Task<DateOnly> ActiveAsync(long emp)
    {
        var today = clock.Today;
        var prev = today.AddDays(-1);
        // 夜班结束后尚在补签窗口，且当天无另一班次时，沿用昨日班次
        var r = await db.OneAsync("""
            select s.id from sched_schedule s join org_employee e on e.id=s.employee_id
            join disp_attendance_group g on g.id=coalesce(e.attendance_group_id,(select id from disp_attendance_group where is_default=1))
            left join disp_daily_statistics ds on ds.employee_id=s.employee_id and ds.work_date=s.work_date
            where s.employee_id=@emp and s.work_date=@prev and s.status='ACTIVE'
            and (s.end_at_utc>=@now or (date(s.end_at_utc+interval 8 hour)=@today
            and timestampadd(minute,coalesce(cast(ds.rule_snapshot->>'$.missing_punch_window_min' as signed),g.missing_punch_window_min),s.end_at_utc)>@now
            and not exists(select 1 from sched_schedule where employee_id=@emp and work_date=@today and status='ACTIVE')))
            """, new { emp, prev, today, now = clock.Now });
        return r.Found ? prev : today;
    }

    internal async Task<Shift> FindAsync(long emp, DateOnly day)
    {
        var key = $"schedule:{emp}:{day.Iso()}";
        if (!db.Writing && await cache.ReadAsync(key) is string cached) return Shift.From(Row.Parse(cached));
        var r = await db.OneAsync("select shift_snapshot from sched_schedule where employee_id=@emp and work_date=@day and status='ACTIVE'", new { emp, day });
        Need(r.Found, 404, 4001);
        var raw = r.S("shift_snapshot");
        if (!db.Writing) cache.Set(key, raw);
        return Shift.From(Row.Parse(raw));
    }
    internal async Task SaveAsync(Actor a, long? id, Row p)
    {
        a.Hr();
        var s = Shift.From(p);
        var day = clock.Today;
        var hours = s.Worked(day, s.At(day, s.Start), s.Finish(day)) / 60d;
        const string fields = "name=@Name,start_time=@Start,end_time=@End,late_grace_min=@Late,early_leave_threshold_min=@Early,cross_day=@cross,work_hours=@hours,break_start=@RestStart,break_end=@RestEnd";
        var args = new { s.Name, s.Start, s.End, s.Late, s.Early, cross = s.End < s.Start, hours, s.RestStart, s.RestEnd, id };
        if (id == null) await db.ExecAsync("insert into sched_shift_template set " + fields, args);
        else
        {
            await db.ExecAsync("update sched_shift_template set " + fields + " where id=@id", args);
            foreach (var r in await db.RowsAsync("select employee_id,work_date from sched_schedule where shift_id=@id and work_date>@day", new { id, day }))
                await AssignAsync(a, r.Id("employee_id"), r.Date("work_date"), id.Value, s, "TEMPLATE");
        }
    }
    private async Task AssignAsync(Actor a, long emp, DateOnly day, long shift, Shift s, string source)
    {
        await db.ExecAsync("""
            insert into sched_schedule(employee_id,work_date,shift_id,source,shift_snapshot,end_at_utc,audit)
            values(@emp,@day,@shift,@source,@snapshot,@finish,json_array(json_object('by',@by,'time',utc_timestamp())))
            on duplicate key update audit=json_array_append(coalesce(audit,json_array()),'$',json_object('by',@by,'old',shift_id,'time',utc_timestamp())),
            shift_id=@shift,source=@source,shift_snapshot=@snapshot,end_at_utc=@finish,settled_at=null
            """, new { emp, day, shift, source, snapshot = JsonSerializer.Serialize(s, Json), finish = s.Finish(day).Utc(), by = a.Id });
        db.AfterCommit.Add(() => cache.Set($"schedule:{emp}:{day.Iso()}"));
    }
    internal async Task<object> BatchAsync(Actor a, Row p)
    {
        a.Hr();
        var ids = JsonSerializer.Deserialize<long[]>(p.S("employeeIds")) ?? [];
        var days = JsonSerializer.Deserialize<DateOnly[]>(p.S("workDates")) ?? [];
        Need(ids.Length is > 0 and <= 500 && days.Length is > 0 and <= 31);
        var shift = p.Id("shiftId");
        var template = await TemplateAsync(shift);
        var active = (await db.RowsAsync("select id from org_employee where status='ACTIVE' and id in @ids", new { ids })).Select(x => x.Id()).ToHashSet();
        foreach (var emp in active)
            foreach (var day in days.Distinct()) await AssignAsync(a, emp, day, shift, template, "BATCH");
        return new { count = active.Count * days.Distinct().Count(), failed = ids.Except(active) };
    }
    internal Task<List<Row>> CalendarAsync(Actor a, DateOnly start) => db.RowsAsync($"""
        select s.id,s.employee_id employeeId,e.name employee,s.work_date workDate,s.shift_id shiftId,s.shift_snapshot snapshot
        from sched_schedule s join org_employee e on e.id=s.employee_id where {a.Scope} and work_date>=@start and work_date<@end order by work_date,e.id
        """, new { start, end = start.AddMonths(1) });
    internal Task<List<Row>> TargetsAsync(Actor a, DateOnly day) => db.RowsAsync("""
        select x.id,x.to_shift_id toShiftId,t.name from sched_swap_assignment x join sched_shift_template t on t.id=x.to_shift_id
        where employee_id=@emp and work_date=@day and revoked_at is null
        """, new { emp = a.Id, day });
    internal async Task DesignateAsync(Actor a, Row p)
    {
        var emp = p.Id("employeeId");
        var target = p.Id("toShiftId");
        var day = p.Date();
        await TemplateAsync(target);
        var row = await db.OneAsync("select department_id from org_employee where id=@emp and status='ACTIVE'", new { emp });
        Need(row.Found, 404, 2001);
        a.Approve(row.Id("department_id"), 3001);
        await db.ExecAsync(p.Bool("enabled") ?
            "insert into sched_swap_assignment(employee_id,work_date,to_shift_id,assigned_by) values(@emp,@day,@target,@by) on duplicate key update assigned_by=@by,revoked_at=null" :
            "update sched_swap_assignment set revoked_at=utc_timestamp() where employee_id=@emp and work_date=@day and to_shift_id=@target",
            new { emp, day, target, by = a.Id });
    }
    private async Task VerifyAsync(long assignment, long emp, DateOnly day, long target)
    {
        Need((await db.OneAsync("select id from sched_swap_assignment where id=@assignment and employee_id=@emp and work_date=@day and to_shift_id=@target and revoked_at is null for update",
            new { assignment, emp, day, target })).Found, 403, 3004);
    }
    internal async Task<object> ApplyAsync(Actor a, Row p)
    {
        var emp = a.Id;
        var day = p.Date();
        var assignment = p.Id("assignmentId");
        var target = p.Id("toShiftId");
        await VerifyAsync(assignment, emp, day, target);
        var r = await db.OneAsync("select shift_id from sched_schedule where employee_id=@emp and work_date=@day for update", new { emp, day });
        Need(r.Found && r.Id("shift_id") != target, 409, 3003);
        var id = await db.InsertAsync("insert into sched_shift_swap_request(employee_id,assignment_id,work_date,from_shift_id,to_shift_id,reason) values(@emp,@assignment,@day,@old,@target,@reason)",
            new { emp, assignment, day, old = r.Id("shift_id"), target, reason = p.Text("reason") });
        return new { id };
    }
    internal async Task ApproveAsync(Actor a, long id, bool approved)
    {
        var r = await db.OneAsync("select r.*,e.department_id from sched_shift_swap_request r join org_employee e on e.id=r.employee_id where r.id=@id and r.status='PENDING' for update", new { id });
        Need(r.Found, 409, 3003);
        a.Approve(r.Id("department_id"));
        if (approved)
        {
            var emp = r.Id("employee_id");
            var day = r.Date("work_date");
            var target = r.Id("to_shift_id");
            await VerifyAsync(r.Id("assignment_id"), emp, day, target);
            Need((await db.OneAsync("select id from sched_schedule where employee_id=@emp and work_date=@day and shift_id=@old for update", new { emp, day, old = r.Id("from_shift_id") })).Found, 409, 3003);
            await AssignAsync(a, emp, day, target, await TemplateAsync(target), "SWAP");
            events.Publish(emp, day, false);
        }
        await db.ExecAsync("update sched_shift_swap_request set approver_id=@by,status=@status where id=@id", new { by = a.Id, status = approved ? "APPROVED" : "REJECTED", id });
    }
}
