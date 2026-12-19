internal sealed class Organization(Store db, Cache cache, Clock clock, PhotoStore photos, ILogger<Organization> log)
{
    internal async Task<List<Row>> EmployeesAsync(Actor a)
    {
        var rows = await db.RowsAsync($"""
        select e.id,e.name,e.emp_no empNo,e.department_id departmentId,d.name department,e.attendance_group_id groupId,
        e.status,e.entry_date entryDate,{(a.Approver ? "e.phone" : "concat(left(e.phone,3),'****',right(e.phone,4))")} phone,e.photo_version photoVersion,e.photo_ref,e.photo_origin
        from org_employee e join org_department d on e.department_id=d.id where {a.Scope} order by e.id
        """);
        foreach (var row in rows)
        {
            if (a.Global) row["photoStatus"] = photos.Status(row.Id(), row);
            else row.Remove("photoVersion");
            row.Remove("photo_ref");
            row.Remove("photo_origin");
        }
        return rows;
    }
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
    internal async Task<Row> EmployeeAsync(Actor a, Row p, CancellationToken ct)
    {
        a.Hr();
        var id = p.Optional("id") ?? 0;
        Need(!p.ContainsKey("photoRef") && !p.ContainsKey("photo_origin") && !p.ContainsKey("photoOrigin"));
        var action = p.ContainsKey("photoAction") ? p.Text("photoAction") : "KEEP";
        Need(action is "KEEP" or "REPLACE" or "DELETE" && (id != 0 || action != "DELETE"));
        Need(action == "REPLACE" || !p.ContainsKey("photoFile"));
        var dept = p.Id("departmentId");
        var empNo = p.Text("empNo");
        var name = p.Text("name");
        var phone = p.S("phone");
        Need(!(await db.OneAsync("select id from org_employee where emp_no=@empNo and id<>@id", new { empNo, id })).Found, 409, 2003);
        Need((await db.OneAsync("select id from org_department where id=@dept", new { dept })).Found);
        if (id == 0)
        {
            id = await db.InsertAsync("insert into org_employee(emp_no,name,department_id,phone,entry_date) values(@empNo,@name,@dept,@phone,@entry)",
                new { empNo, name, dept, phone, entry = p.V("entryDate") == null ? clock.Today : p.Date("entryDate") });
            if (p.ContainsKey("groupId")) await AssignAsync(a, id, p);
            return await SavePhotoAsync(a, id, new Row { ["photo_version"] = 0 }, p, action, ct);
        }
        var status = p.Text("status");
        Need(status is "ACTIVE" or "RESIGNED");
        var old = await db.OneAsync("select department_id,photo_ref,photo_origin,photo_version from org_employee where id=@id for update", new { id });
        Need(old.Found, 404, 2001);
        if (action != "KEEP" || p.ContainsKey("photoVersion"))
            Need(old.Int("photo_version") == p.Int("photoVersion"), 409, 2002);
        await db.ExecAsync("update org_employee set emp_no=@empNo,name=@name,department_id=@dept,phone=@phone,status=@status where id=@id", new { empNo, name, dept, phone, status, id });
        if (status != "ACTIVE") await db.ExecAsync("update sys_user set token_hash=null where employee_id=@id", new { id });
        var previous = old.Id("department_id");
        if (previous != dept) await db.ExecAsync("update rep_monthly_report set need_recompute=1,revision=revision+1 where department_id in(0,@previous,@dept)", new { previous, dept });
        if (p.ContainsKey("groupId")) await AssignAsync(a, id, p);
        return await SavePhotoAsync(a, id, old, p, action, ct);
    }

    private async Task<Row> SavePhotoAsync(Actor actor, long id, Row old, Row p, string action, CancellationToken ct)
    {
        int version = old.Int("photo_version");
        string status = photos.Status(id, old);
        if (action != "KEEP")
        {
            string? key = null;
            if (action == "REPLACE")
            {
                var raw = PhotoImage.Decode(p.S("photoFile"), 2004);
                try
                {
                    var image = PhotoImage.Normalize(raw, 1600, 2004);
                    key = await photos.SaveAsync(id, image, PhotoImage.Normalize(image, 96, 2004), ct);
                }
                finally { CryptographicOperations.ZeroMemory(raw); }
            }
            version++;
            await db.ExecAsync("update org_employee set photo_ref=@key,photo_origin=@origin,photo_version=@version where id=@id",
                new { key, origin = key == null ? null : "MANAGED", version, id });
            await RevokeAsync(id);
            status = key == null ? "NONE" : "AVAILABLE";
            db.AfterCommit.Add(() =>
            {
                if (old.S("photo_origin") == "MANAGED") photos.Retire(id, old.S("photo_ref"));
                log.LogInformation("Photo {Action} committed by {Actor} for {Employee} version {Version}", action, actor.Id, id, version);
            });
        }
        return new Row { ["id"] = id, ["photoVersion"] = version, ["photoStatus"] = status };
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
    internal async Task<Row> ProfileAsync(long emp)
    {
        var row = await db.OneAsync("""
            select e.photo_version photoVersion,e.photo_ref,e.photo_origin,exists(select 1 from org_face_consent c
            where c.employee_id=e.id and e.photo_version=c.photo_version and c.purpose='ATTENDANCE' and c.revoked_at is null) granted
            from org_employee e where e.id=@emp
            """, new { emp });
        var status = photos.Status(emp, row, true);
        return new Row { ["photoVersion"] = row.Int("photoVersion"), ["photoStatus"] = status,
            ["hasPhoto"] = status == "AVAILABLE", ["granted"] = row.Int("granted") == 1 };
    }

    internal async Task<IResult> PreviewAsync(Actor a, long id, string variant, int version, HttpResponse response)
    {
        Need(a.Global || a.Id == id, 403, 5001);
        Need(variant is "thumb" or "preview");
        var row = await db.OneAsync("select photo_ref,photo_origin,photo_version from org_employee where id=@id", new { id });
        Need(row.Found, 404, 2007);
        Need(row.Int("photo_version") == version, 409, 2002);
        var bytes = photos.Read(id, row, variant == "thumb");
        if (row.S("photo_origin") != "MANAGED")
        {
            var original = bytes;
            try { bytes = PhotoImage.Normalize(original, variant == "thumb" ? 96 : 1600, 2007); }
            finally { CryptographicOperations.ZeroMemory(original); }
        }
        response.Headers.CacheControl = "private, no-store";
        response.Headers.XContentTypeOptions = "nosniff";
        return Results.Bytes(bytes, "image/jpeg");
    }

    private Task<int> RevokeAsync(long emp) => db.ExecAsync("update org_face_consent set revoked_at=utc_timestamp() where employee_id=@emp and revoked_at is null", new { emp });
    internal async Task<Row> ConsentAsync(long emp, Row p)
    {
        Need(!p.ContainsKey("employeeId"));
        var granted = p.Bool("granted");
        var version = p.Int("photoVersion");
        var row = await db.OneAsync("select photo_version,photo_ref,photo_origin from org_employee where id=@emp for update", new { emp });
        Need(row.V("photo_ref") != null && row.Int("photo_version") == version, 409, 2002);
        if (granted) Need(photos.Status(emp, row, true) == "AVAILABLE", 422, 2007);
        await RevokeAsync(emp);
        db.AfterCommit.Add(() => log.LogInformation("Consent {Granted} committed by employee {Employee} version {Version}", granted, emp, version));
        if (granted) await db.ExecAsync("insert into org_face_consent(employee_id,photo_version,purpose,granted_at) values(@emp,@version,'ATTENDANCE',utc_timestamp())", new { emp, version });
        return await ProfileAsync(emp);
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
