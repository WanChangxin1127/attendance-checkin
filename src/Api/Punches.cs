using Microsoft.Extensions.Caching.Memory;
internal sealed class Punches(Store db, Schedule schedule, Organization org, Clock clock, Verification verifier,
    IMemoryCache fallback, ILogger<Punches> log, AttendanceEvents events)
{
    internal async Task<object> TodayAsync(long emp)
    {
        var day = await schedule.ActiveAsync(emp);
        var shift = await schedule.FindAsync(emp, day);
        var rules = await org.RulesAsync(emp);
        return new
        {
            workDate = day,
            shift,
            serverTime = clock.Now,
            mockFace = verifier.Mock,
            lateGraceMin = shift.Late ?? rules.Int("late_grace_min"),
            earlyLeaveThresholdMin = shift.Early ?? rules.Int("early_leave_threshold_min"),
            radius = rules.Int("geofence_radius_meters"),
            office = await org.FenceAsync(),
            records = await db.RowsAsync("""
                select id,direction,check_time checkTime,check_type checkType,status,face_score faceScore from chk_attendance_record
                where employee_id=@emp and work_date=@day and valid_direction is not null order by check_time
                """, new { emp, day })
        };
    }
    private async Task ValidateLocationAsync(Row p, int radius)
    {
        var lat = p.Number("lat");
        var lng = p.Number("lng");
        Need(Math.Abs(lat) <= 90 && Math.Abs(lng) <= 180);
        var r = await org.FenceAsync();
        const double rad = Math.PI / 180;
        var a = Math.Pow(Math.Sin((lat - r.Number("lat")) * rad / 2), 2) + Math.Cos(lat * rad) * Math.Cos(r.Number("lat") * rad) * Math.Pow(Math.Sin((lng - r.Number("lng")) * rad / 2), 2);
        Need(12742000 * Math.Asin(Math.Sqrt(Math.Min(1, a))) <= radius, 403, 4002, new { status = "REJECTED" });
    }
    private async Task<double?> VerifyAsync(long emp, DateOnly day, string direction, Row p, Row rules, CancellationToken ct)
    {
        var r = await db.OneAsync("""
            select c.id,e.photo_ref from org_face_consent c join org_employee e on e.id=c.employee_id and e.photo_version=c.photo_version
            where c.employee_id=@emp and c.revoked_at is null and e.photo_ref is not null and c.purpose='ATTENDANCE' for update
            """, new { emp });
        Need(r.Found, 403, 4009);
        var key = (emp, day, direction, r.Id());
        if (p.ContainsKey("fallbackId"))
        {
            Need(fallback.Get<string>(key) == p.Text("fallbackId") && p.ContainsKey("lat") && p.ContainsKey("lng") && !p.ContainsKey("wifiProof"));
            fallback.Remove(key);
            return null;
        }
        fallback.Remove(key);
        var score = await verifier.FaceAsync(emp, r.Text("photo_ref"), p.S("capture"), ct);
        if (score != null)
        {
            Need(score is >= 0 and <= 1, 403, 4003);
            Need(score >= rules.Number("face_score_threshold"), 403, 4003, new { reason = "LOW_SCORE" });
        }
        else
        {
            log.LogWarning("Face fallback required for employee {Employee}", emp);
            if (!p.ContainsKey("lat") && !p.ContainsKey("wifiProof"))
            {
                var fallbackId = Guid.NewGuid().ToString();
                fallback.Set(key, fallbackId, TimeSpan.FromMinutes(2));
                throw new Fault(422, 4010, new { fallbackId });
            }
        }
        return score;
    }
    internal async Task<IResult> SubmitAsync(long emp, Row p, CancellationToken ct)
    {
        var day = await schedule.ActiveAsync(emp);
        if (p.ContainsKey("workDate")) Need(day == p.Date(), 409, 4001);
        var direction = p.Text("direction");
        var method = p.Text("checkType");
        Need(direction is "IN" or "OUT" && method is "GPS" or "WIFI" or "FACE");
        // 数据库串行化同一员工的写入，唯一索引保护方向幂等
        Need((await db.OneAsync("select id from org_employee where id=@emp and status='ACTIVE' for update", new { emp })).Found, 403, 2001);
        var shift = await schedule.FindAsync(emp, day);
        var g = await org.RulesAsync(emp);
        var now = clock.Now;
        var old = await db.OneAsync("select * from chk_attendance_record where employee_id=@emp and work_date=@day and valid_direction=@direction for update", new { emp, day, direction });
        if (old.Found)
        {
            var first = old.Time("check_time");
            Need(old.S("requested_type") == method && now < first.AddMinutes(g.Int("idempotency_window_min")), 409, 4005, new { direction, originalCheckTime = first });
            return Results.Ok(new { id = old.Id(), code = 4004, checkTime = first, direction, status = old.S("status") });
        }
        var left = shift.Finish(day) - now.Local();
        if (direction == "OUT" && left > TimeSpan.Zero && p.V("earlyOutConfirmed") is not true)
        {
            var threshold = shift.Early ?? g.Int("early_leave_threshold_min");
            throw new Fault(409, 4006, new { minutes = (int)Math.Ceiling(left.TotalMinutes), threshold, early = left.TotalMinutes > threshold });
        }
        var score = method == "FACE" ? await VerifyAsync(emp, day, direction, p, g, ct) : null;
        var actual = method == "FACE" && score == null ? (p.ContainsKey("wifiProof") ? "WIFI" : "GPS") : method;
        var ssid = actual == "WIFI" ? await verifier.WifiAsync(emp, p.S("wifiProof"), ct) : null;
        if (actual == "GPS") await ValidateLocationAsync(p, g.Int("geofence_radius_meters"));
        var status = actual == method ? "VALID" : "DEGRADED";
        var id = await db.InsertAsync("""
            insert into chk_attendance_record(employee_id,work_date,direction,check_time,requested_type,check_type,wifi_ssid,face_score,status,idempotency_key)
            values(@emp,@day,@direction,@now,@method,@actual,@ssid,@score,@status,@key)
            """, new { emp, day, direction, now, method, actual, ssid, score, status, key = $"{emp}:{day.Iso()}:{direction}" });
        events.Publish(emp, day, true);
        db.AfterCommit.Add(() => { log.LogInformation("Punch saved {Id} {Direction} {Status}", id, direction, status); });
        return Results.Json(new { id, checkTime = now, direction, status, checkType = actual }, statusCode: 201);
    }
}
