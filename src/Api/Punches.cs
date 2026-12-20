using Microsoft.Extensions.Caching.Memory;
internal sealed class Punches(Store db, Schedule schedule, Organization org, Clock clock, Verification verifier, WifiSettings wifi, PhotoStore photos,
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
            faceEnabled = verifier.Enabled,
            lateGraceMin = shift.Late ?? rules.Int("late_grace_min"),
            earlyLeaveThresholdMin = shift.Early ?? rules.Int("early_leave_threshold_min"),
            radius = rules.Int("geofence_radius_meters"),
            office = await org.FenceAsync(),
            records = await db.RowsAsync("""
                select id,direction,check_time checkTime,requested_type requestedType,check_type checkType,status,location_name locationName,location_source locationSource,face_score faceScore from chk_attendance_record
                where employee_id=@emp and work_date=@day and valid_direction is not null order by check_time
                """, new { emp, day })
        };
    }
    internal static bool InsideFence(double distance, int radius) => distance <= radius;

    private async Task<string> ValidateLocationAsync(double lat, double lng, int radius)
    {
        Need(Math.Abs(lat) <= 90 && Math.Abs(lng) <= 180);
        var r = await org.FenceAsync();
        const double rad = Math.PI / 180;
        var a = Math.Pow(Math.Sin((lat - r.Number("lat")) * rad / 2), 2) + Math.Cos(lat * rad) * Math.Cos(r.Number("lat") * rad) * Math.Pow(Math.Sin((lng - r.Number("lng")) * rad / 2), 2);
        var office = r.S("office_name");
        Need(InsideFence(12742000 * Math.Asin(Math.Sqrt(Math.Min(1, a))), radius), 403, 4002, new { status = "REJECTED", office, radius });
        return office;
    }

    private async Task<(double? Score, string? Office)> VerifyAsync(long emp, DateOnly day, string direction, Row p, Row rules, CancellationToken ct)
    {
        Need(verifier.Enabled, 422, 4014);
        var r = await db.OneAsync("""
            select c.id,e.photo_ref,e.photo_origin,e.photo_version from org_face_consent c join org_employee e on e.id=c.employee_id and e.photo_version=c.photo_version
            where c.employee_id=@emp and c.revoked_at is null and e.photo_ref is not null and c.purpose='ATTENDANCE' for update
            """, new { emp });
        Need(r.Found && p.Optional("photoVersion") == r.Int("photo_version"), 403, 4009);
        Need(photos.Status(emp, r) == "AVAILABLE", 422, 2007);
        var key = (emp, day, direction, r.Id(), r.Int("photo_version"));
        // 员工行锁串行化同一员工的凭据消费。只有已通过照片围栏的 SDK 故障才能生成凭据
        if (p.ContainsKey("fallbackId"))
        {
            bool gps = p.ContainsKey("lat") && p.ContainsKey("lng");
            Need(fallback.Get<(string Id, DateTime Until)>(key) is var ticket && ticket.Until > clock.Now && ticket.Id == p.Text("fallbackId") && !p.ContainsKey("capture")
                && (gps ^ p.ContainsKey("wifiProof")));
            fallback.Remove(key);
            return (null, null);
        }
        fallback.Remove(key);
        if (verifier.Mock)
        {
            Need(!p.ContainsKey("capture"));
            var location = await ValidateLocationAsync(p.Number("lat"), p.Number("lng"), rules.Int("geofence_radius_meters"));
            Need(0.93 >= rules.Number("face_score_threshold"), 403, 4003);
            return (0.93, location);
        }
        var original = PhotoImage.Decode(p.S("capture"), 4013);
        byte[]? reference = null, current = null;
        try
        {
            current = PhotoImage.Normalize(original, 1600, 4013);
            var coords = PhotoGps.Read(original);
            var office = await ValidateLocationAsync(coords.Lat, coords.Lng, rules.Int("geofence_radius_meters"));
            reference = photos.Read(emp, r, false);
            var normalized = PhotoImage.Normalize(reference, 1600, 2007);
            double? score;
            try { score = await verifier.FaceAsync(emp, normalized, current, ct); }
            finally { CryptographicOperations.ZeroMemory(normalized); }
            if (score == null)
            {
                log.LogWarning("Face fallback required for employee {Employee}", emp);
                var fallbackId = Guid.NewGuid().ToString("N");
                fallback.Set(key, (fallbackId, clock.Now.AddMinutes(2)), TimeSpan.FromMinutes(2));
                throw new Fault(422, 4010, new { fallbackId });
            }
            Need(score is >= 0 and <= 1, 403, 4003);
            Need(score >= rules.Number("face_score_threshold"), 403, 4003, new { reason = "LOW_SCORE" });
            return (score, office);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(original);
            if (reference != null) CryptographicOperations.ZeroMemory(reference);
            if (current != null) CryptographicOperations.ZeroMemory(current);
        }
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
            return Results.Ok(new { id = old.Id(), code = 4004, checkTime = first, direction, status = old.S("status"), requestedType = method, checkType = old.S("check_type"), faceScore = old.V("face_score"), locationName = old.V("location_name"), locationSource = old.V("location_source") });
        }
        var left = shift.Finish(day) - now.Local();
        if (direction == "OUT" && left > TimeSpan.Zero && p.V("earlyOutConfirmed") is not true)
        {
            var threshold = shift.Early ?? g.Int("early_leave_threshold_min");
            throw new Fault(409, 4006, new { minutes = (int)Math.Ceiling(left.TotalMinutes), threshold, early = left.TotalMinutes > threshold });
        }
        (double? score, string? office) = method == "FACE" ? await VerifyAsync(emp, day, direction, p, g, ct) : (null, null);
        var actual = method == "FACE" && score == null ? (p.ContainsKey("wifiProof") ? "WIFI" : "GPS") : method;
        var ssid = actual == "WIFI" ? await wifi.VerifyAsync(emp, p.S("wifiProof"), ct) : null;
        if (actual == "GPS") office = await ValidateLocationAsync(p.Number("lat"), p.Number("lng"), g.Int("geofence_radius_meters"));
        var source = actual == "WIFI" ? "TRUSTED_WIFI" : actual == "GPS" || verifier.Mock ? "DEVICE_GPS" : "PHOTO_GPS";
        var demo = method == "FACE" && verifier.Mock;
        var status = actual == method ? "VALID" : "DEGRADED";
        var id = await db.InsertAsync("""
            insert into chk_attendance_record(employee_id,work_date,direction,check_time,requested_type,check_type,wifi_ssid,face_score,status,idempotency_key,location_name,location_source,is_demo)
            values(@emp,@day,@direction,@now,@method,@actual,@ssid,@score,@status,@key,@office,@source,@demo)
            """, new { emp, day, direction, now, method, actual, ssid, score, status, office, source, demo, key = $"{emp}:{day.Iso()}:{direction}" });
        events.Publish(emp, day, true);
        db.AfterCommit.Add(() => { log.LogInformation("Punch saved {Id} {Direction} {Status}", id, direction, status); });
        return Results.Json(new { id, checkTime = now, direction, status, requestedType = method, checkType = actual, faceScore = score, locationName = office, locationSource = source }, statusCode: 201);
    }
}
