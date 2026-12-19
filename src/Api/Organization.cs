using System.Text.RegularExpressions;
internal sealed class Organization(Store db, Cache cache, Clock clock)
{
    internal Task<List<Row>> EmployeesAsync(Actor a) => db.RowsAsync($"""
        select e.id,e.name,e.emp_no empNo,e.department_id departmentId,d.name department,e.attendance_group_id groupId,
        e.status,e.entry_date entryDate,{(a.Approver ? "e.phone" : "concat(left(e.phone,3),'****',right(e.phone,4))")} phone,e.photo_version photoVersion
        from org_employee e join org_department d on e.department_id=d.id where {a.Scope} order by e.id
        """);
    internal async Task DepartmentAsync(Actor a, Row p)
    {
        a.Hr();
        var id = p.Optional("id") ?? 0;
        var parent = p.Optional("parentId");
        HashSet<long> seen = [id];
        for (var n = parent; n != null;)
        {
            Need(seen.Add(n.Value));
            var row = await db.OneAsync("select parent_id from org_department where id=@n for update", new { n });
            Need(row.Found);
            n = row.Optional("parent_id");
        }
        await db.ExecAsync(id == 0 ? "insert into org_department(name,parent_id,manager_id) values(@name,@parent,@manager)" :
            "update org_department set name=@name,parent_id=@parent,manager_id=@manager where id=@id",
            new { name = p.Text("name"), parent, manager = p.Optional("managerId"), id });
    }
    internal async Task EmployeeAsync(Actor a, Row p)
    {
        a.Hr();
        var id = p.Optional("id") ?? 0;
        var dept = p.Id("departmentId");
        var empNo = p.Text("empNo");
        var name = p.Text("name");
        var phone = p.S("phone");
        Need(!(await db.OneAsync("select id from org_employee where emp_no=@empNo and id<>@id", new { empNo, id })).Found, 409, 2003);
        Need((await db.OneAsync("select id from org_department where id=@dept", new { dept })).Found);
        if (id == 0)
        {
            await db.ExecAsync("insert into org_employee(emp_no,name,department_id,phone,entry_date) values(@empNo,@name,@dept,@phone,@entry)",
                new { empNo, name, dept, phone, entry = p.V("entryDate") == null ? clock.Today : p.Date("entryDate") });
            return;
        }
        var status = p.Text("status");
        Need(status is "ACTIVE" or "RESIGNED");
        var old = await db.OneAsync("select department_id from org_employee where id=@id for update", new { id });
        Need(old.Found, 404, 2001);
        await db.ExecAsync("update org_employee set emp_no=@empNo,name=@name,department_id=@dept,phone=@phone,status=@status where id=@id", new { empNo, name, dept, phone, status, id });
        if (status != "ACTIVE") await db.ExecAsync("update sys_user set token_hash=null where employee_id=@id", new { id });
        var previous = old.Id("department_id");
        if (previous != dept) await db.ExecAsync("update rep_monthly_report set need_recompute=1,revision=revision+1 where department_id in(0,@previous,@dept)", new { previous, dept });
    }
    internal async Task UserAsync(Actor a, Row p)
    {
        a.Admin();
        var emp = p.Id("employeeId");
        var role = p.Text("role");
        var status = p.Text("status");
        Need(emp != a.Id && role is "EMPLOYEE" or "SUPERVISOR" or "HR_ADMIN" or "SYS_ADMIN" && status is "ACTIVE" or "DISABLED");
        if (p.Optional("id") is long id)
            await db.ExecAsync("update sys_user set role=@role,status=@status,token_hash=null where id=@id and employee_id=@emp", new { id, role, status, emp });
        else
            await db.ExecAsync("insert into sys_user(username,password_hash,employee_id,role,status) values(@name,@hash,@emp,@role,@status)",
                new { name = p.Text("username"), hash = Encode(p.Text("password")), emp, role, status });
    }
    internal Task<Row> ProfileAsync(long emp) => db.OneAsync("""
        select e.photo_version photoVersion,e.photo_ref is not null hasPhoto,exists(select 1 from org_face_consent c
        where c.employee_id=e.id and c.photo_version=e.photo_version and revoked_at is null) granted from org_employee e where e.id=@emp
        """, new { emp });
    private Task<int> RevokeAsync(long emp) => db.ExecAsync("update org_face_consent set revoked_at=utc_timestamp() where employee_id=@emp and revoked_at is null", new { emp });
    internal async Task<Row> ConsentAsync(long emp, Row p)
    {
        Need(!p.ContainsKey("employeeId"));
        var granted = p.Bool("granted");
        var version = p.Int("photoVersion");
        var row = await db.OneAsync("select photo_version,photo_ref from org_employee where id=@emp for update", new { emp });
        Need(row.V("photo_ref") != null && row.Int("photo_version") == version, 409, 2002);
        await RevokeAsync(emp);
        if (granted) await db.ExecAsync("insert into org_face_consent(employee_id,photo_version,purpose,granted_at) values(@emp,@version,'ATTENDANCE',utc_timestamp())", new { emp, version });
        return await ProfileAsync(emp);
    }
    internal async Task PhotoAsync(Actor a, long id, Row p)
    {
        a.Hr();
        var photo = p.Text("photoRef");
        Need(Regex.IsMatch(photo, @"\A[A-Za-z0-9_-]{1,100}\z"));
        Need(await db.ExecAsync("update org_employee set photo_ref=@photo,photo_version=photo_version+1 where id=@id", new { photo, id }) == 1, 404, 2001);
        await RevokeAsync(id);
    }
    internal async Task AssignAsync(Actor a, long id, Row p)
    {
        a.Hr();
        var groupId = p.Optional("groupId");
        if (groupId != null) Need((await db.OneAsync("select id from disp_attendance_group where id=@groupId", new { groupId })).Found);
        Need(await db.ExecAsync("update org_employee set attendance_group_id=@groupId where id=@id", new { id, groupId }) > 0, 404, 2001);
    }
    internal async Task GroupAsync(Actor a, long? id, Row p)
    {
        a.Hr();
        var name = p.Text("name");
        int late = p.Int("lateGraceMin"), early = p.Int("earlyLeaveThresholdMin"), due = p.Int("missingPunchWindowMin"),
            radius = p.Int("geofenceRadiusMeters"), window = p.Int("idempotencyWindowMin");
        var score = p.Number("faceScoreThreshold");
        var def = p.V("isDefault") is true;
        Need(late is >= 0 and <= 720 && early is >= 0 and <= 720 && due is >= 0 and <= 1440 && radius is > 0 and <= 100000 &&
            window is > 0 and <= 1440 && score is >= 0 and <= 1, 400, 5005);
        var old = id == null ? new Row() : await db.OneAsync("select * from disp_attendance_group where id=@id for update", new { id });
        Need(id == null || old.Found, 404, 5005);
        old.Remove("audit");
        Need(def || old.V("is_default") is not true, 400, 5005);
        if (def) await db.ExecAsync("update disp_attendance_group set is_default=0,version=version+1 where is_default=1 and id<>@current", new { current = id ?? 0 });
        var log = JsonSerializer.Serialize(new { @operator = a.Id, time = clock.Now, before = old, after = new { name, late, early, due, radius, score, window, def } });
        var args = new { id, name, late, early, due, radius, score, window, def, log, version = id == null ? 0 : p.Int("version") };
        const string fields = "name=@name,late_grace_min=@late,early_leave_threshold_min=@early,missing_punch_window_min=@due,geofence_radius_meters=@radius,face_score_threshold=@score,idempotency_window_min=@window,is_default=@def";
        if (id == null) await db.ExecAsync("insert into disp_attendance_group set " + fields + ",audit=json_array(cast(@log as json))", args);
        else Need(await db.ExecAsync("update disp_attendance_group set " + fields + ",audit=json_array_append(coalesce(audit,json_array()),'$',cast(@log as json)),version=version+1 where id=@id and version=@version", args) == 1, 409, 5006);
        db.AfterCommit.Add(() => cache.Set("group:" + id));
    }
    internal async Task<Row> RulesAsync(long emp)
    {
        var source = await db.OneAsync("select coalesce(attendance_group_id,(select id from disp_attendance_group where is_default=1)) gid from org_employee where id=@emp", new { emp });
        Need(source.Found, 404, 2001);
        var id = source.Id("gid");
        var key = "group:" + id;
        if (!db.Writing && await cache.ReadAsync(key) is string raw) return Row.Parse(raw);
        var row = await db.OneAsync("select * from disp_attendance_group where id=@id", new { id });
        Need(row.Found, 404, 2001);
        row.Remove("audit");
        if (!db.Writing) cache.Set(key, JsonSerializer.Serialize(row));
        return row;
    }
    internal Task<Row> FenceAsync() => db.OneAsync("select * from chk_geofence_config where id=1");
    internal async Task SetFenceAsync(Actor a, Row p)
    {
        a.Hr();
        var lat = p.Number("lat");
        var lng = p.Number("lng");
        Need(Math.Abs(lat) <= 90 && Math.Abs(lng) <= 180);
        await db.ExecAsync("update chk_geofence_config set office_name=@name,lat=@lat,lng=@lng where id=1", new { name = p.Text("name"), lat, lng });
    }
}
