internal static class Routes
{
    private static Actor User(HttpContext ctx) => (Actor)ctx.Items[typeof(Actor)]!;
    private static Row Body(JsonElement body) => body.ValueKind == JsonValueKind.Object ? Row.Parse(body.GetRawText()) : throw new Fault(400, 9001);

    internal static void Map(WebApplication app)
    {
        var api = app.MapGroup("/api");
        api.AddEndpointFilter(async (context, next) =>
        {
            var ctx = context.HttpContext;
            var request = ctx.Request;
            var services = ctx.RequestServices;
            var db = services.GetRequiredService<Store>();
            await services.GetRequiredService<MySqlConnection>().OpenAsync(ctx.RequestAborted);
            if (!request.Path.Equals("/api/auth/login", StringComparison.OrdinalIgnoreCase))
                ctx.Items[typeof(Actor)] = await services.GetRequiredService<Identity>().ResolveAsync(request.Headers.Authorization.ToString());
            if (!HttpMethods.IsGet(request.Method) || request.Path.StartsWithSegments("/api/report")) await db.BeginAsync();
            var result = await next(context);
            await db.CommitAsync();
            return result;
        });
        api.MapPost("/auth/login", (Identity identity, JsonElement body) => identity.LoginAsync(Body(body)));
        api.MapGet("/auth/me", (HttpContext c) => User(c));
        api.MapPut("/auth/password", async (HttpContext c, Identity identity, PasswordChange input) =>
        {
            await identity.ChangePasswordAsync(User(c), c.Request.Headers.Authorization.ToString(), input, c.RequestAborted);
            return TypedResults.NoContent();
        }).Produces(400).Produces(401).Produces(429);
        api.MapPost("/auth/logout", async (HttpContext c, Store db) => { await db.ExecAsync("update sys_user set token_hash=null,expires_at=null where employee_id=@id", new { User(c).Id }); });
        api.MapGet("/employees", (HttpContext c, Organization org) => org.EmployeesAsync(User(c)));
        api.MapPost("/employees", (HttpContext c, Organization org, JsonElement body) => org.EmployeeAsync(User(c), Body(body), c.RequestAborted));
        api.MapGet("/departments", (HttpContext c, Store db) => db.RowsAsync("select * from org_department where @all=1 or id=@dept", new { all = User(c).Global, dept = User(c).DepartmentId }));
        api.MapPost("/departments", (HttpContext c, Organization org, JsonElement body) => org.DepartmentAsync(User(c), Body(body)));
        api.MapGet("/users", (HttpContext c, Store db) =>
        {
            User(c).Admin();
            return db.RowsAsync("select u.id,u.username,u.employee_id employeeId,u.role,u.status,e.name from sys_user u join org_employee e on e.id=u.employee_id");
        });
        api.MapPost("/users", (HttpContext c, Organization org, JsonElement body) => org.UserAsync(User(c), Body(body)));
        api.MapGet("/employees/me/face-consent", (HttpContext c, Organization org) => org.ProfileAsync(User(c).Id));
        api.MapPut("/employees/me/face-consent", (HttpContext c, Organization org, JsonElement body) => org.ConsentAsync(User(c).Id, Body(body)));
        api.MapGet("/employees/{id:long}/photo", (HttpContext c, Organization org, long id, string variant, int version) =>
            org.PreviewAsync(User(c), id, variant, version, c.Response)).Produces(200, contentType: "image/jpeg");
        api.MapPut("/employees/{id:long}/photo", (HttpContext c, long id) =>
        {
            User(c).Hr();
            return Results.Json(new Fault(410, 2008).Response(), statusCode: 410);
        });
        api.MapPut("/employees/{id:long}/attendance-group", (HttpContext c, Organization org, long id, JsonElement body) => org.AssignAsync(User(c), id, Body(body)));
        api.MapGet("/settings/attendance-groups", (HttpContext c, Store db) =>
        {
            User(c).Hr();
            return db.RowsAsync("select * from disp_attendance_group order by id");
        });
        api.MapPost("/settings/attendance-groups", (HttpContext c, Organization org, JsonElement body) => org.GroupAsync(User(c), null, Body(body)));
        api.MapPut("/settings/attendance-groups/{id:long}", (HttpContext c, Organization org, long id, JsonElement body) => org.GroupAsync(User(c), id, Body(body)));
        var wifi = api.MapGroup("/settings/wifi");
        wifi.MapGet("", (HttpContext c, WifiSettings settings) => settings.ListAsync(User(c)));
        wifi.MapPost("", (HttpContext c, WifiSettings settings, JsonElement body) =>
            settings.SaveAsync(User(c), null, Body(body), 0, false)).Produces(201);
        wifi.MapPut("/{id:long}", (HttpContext c, WifiSettings settings, long id, JsonElement body) =>
        {
            var form = Body(body);
            return settings.SaveAsync(User(c), id, form, form.Int("version"), form.V("confirmLast") is true);
        }).Produces(204);
        wifi.MapDelete("/{id:long}", (HttpContext c, WifiSettings settings, long id, int version, bool? confirmLast) =>
            settings.SaveAsync(User(c), id, null, version, confirmLast == true)).Produces(204);
        api.MapGet("/settings/fence", (Organization org) => org.FenceAsync());
        api.MapPut("/settings/fence", (HttpContext c, Organization org, JsonElement body) => org.SetFenceAsync(User(c), Body(body)));

        var schedule = api.MapGroup("/schedule");
        schedule.MapGet("/calendar", (HttpContext c, Schedule s, string month) => s.CalendarAsync(User(c), Month(month)));
        schedule.MapGet("/templates", (Store db) => db.RowsAsync("select * from sched_shift_template order by id"));
        schedule.MapPost("/templates", (HttpContext c, Schedule s, long? id, JsonElement body) => s.SaveAsync(User(c), id, Body(body)));
        schedule.MapPost("/batch", (HttpContext c, Schedule s, JsonElement body) => s.BatchAsync(User(c), Body(body)));
        schedule.MapGet("/swap-assignments", (HttpContext c, Schedule s, DateOnly workDate) => s.TargetsAsync(User(c), workDate));
        schedule.MapPut("/swap-assignments", (HttpContext c, Schedule s, JsonElement body) => s.DesignateAsync(User(c), Body(body)));
        schedule.MapGet("/swap", (HttpContext c, Store db) => db.RowsAsync($"""
            select r.*,e.name employee,t.name target from sched_shift_swap_request r join org_employee e on r.employee_id=e.id
            join sched_shift_template t on t.id=r.to_shift_id where {User(c).Scope} order by r.id desc
            """));
        schedule.MapPost("/swap", (HttpContext c, Schedule s, JsonElement body) => s.ApplyAsync(User(c), Body(body)));
        schedule.MapPost("/swap/{id:long}/approve", (HttpContext c, Schedule s, long id, JsonElement body) => s.ApproveAsync(User(c), id, Body(body).Bool("approved")));
        api.MapGet("/attendance/today", (HttpContext c, Punches punches) => punches.TodayAsync(User(c).Id));
        api.MapPost("/attendance/check-in", (HttpContext c, Punches punches, JsonElement body, CancellationToken ct) => punches.SubmitAsync(User(c).Id, Body(body), ct));
        api.MapGet("/attendance/exceptions", (HttpContext c, Disposition d, string month, long? deptId, string? type) => d.ExceptionsAsync(User(c), Month(month), deptId, type));
        api.MapPut("/attendance/exceptions/{id:long}/waive", (HttpContext c, Disposition d, long id) => d.WaiveAsync(User(c), id));
        api.MapGet("/makeup", (HttpContext c, Store db) => db.RowsAsync($"select q.*,e.name employee from disp_makeup_request q join org_employee e on e.id=q.employee_id where {User(c).Scope} order by q.id desc"));
        api.MapPost("/makeup", (HttpContext c, Disposition d, JsonElement body) => d.ApplyAsync(User(c), Body(body)));
        api.MapPost("/makeup/{id:long}/approve", (HttpContext c, Disposition d, long id, JsonElement body, CancellationToken ct) => d.ApproveAsync(User(c), id, Body(body), ct));
        api.MapGet("/messages", (HttpContext c, Disposition d, int? page, int? size) => d.InboxAsync(User(c).Id, page ?? 1, size ?? 50));
        api.MapPut("/messages/{id:long}/read", async (HttpContext c, Store db, long id) =>
        {
            Need(await db.ExecAsync("update disp_site_message set read_at=coalesce(read_at,utc_timestamp()) where employee_id=@emp and id=@id", new { emp = User(c).Id, id }) > 0, 403, 5001);
        });
        api.MapGet("/report/monthly", (HttpContext c, Reports r, string month, long? deptId) => r.MonthlyAsync(User(c), Month(month), deptId));
        api.MapGet("/report/monthly/export", (HttpContext c, Reports r, string month, long? deptId, CancellationToken ct) => r.ExportAsync(User(c), Month(month), deptId, ct));
    }
}
