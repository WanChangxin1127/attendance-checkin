using Microsoft.Extensions.Caching.Memory;

internal sealed class Identity(Store db, IMemoryCache cache)
{
    internal async Task<Actor> ResolveAsync(string header)
    {
        Need(header.StartsWith("Bearer ", StringComparison.Ordinal) && header.Length > 7, 401, 1002);
        var row = await db.OneAsync("""
            select e.id,e.department_id,e.name,u.role,u.username from sys_user u join org_employee e on u.employee_id=e.id
            where u.token_hash=@hash and expires_at>utc_timestamp() and u.status='ACTIVE' and e.status='ACTIVE'
            """, new { hash = Hash(header[7..]) });
        Need(row.Found, 401, 1002);
        return new(row.Id(), row.Id("department_id"), row.Text("name"), row.Text("role"), row.Text("username"));
    }
    internal async Task ChangePasswordAsync(Actor actor, string header, PasswordChange input, CancellationToken ct)
    {
        var current = input.CurrentPassword?.Trim() ?? "";
        var next = input.NewPassword?.Trim() ?? "";
        Need(current.Length > 0);
        Need(ValidPasswordLength(next), 400, 1006);

        // 过滤器鉴权后可能已发生登录或改密，拿到行锁时再次核对会话
        var user = await db.OneAsync("""
            select u.id,u.password_hash from sys_user u join org_employee e on e.id=u.employee_id
            where u.employee_id=@employee and u.token_hash=@token and u.expires_at>utc_timestamp()
            and u.status='ACTIVE' and e.status='ACTIVE' for update
            """, new { employee = actor.Id, token = Hash(header[7..]) });
        Need(user.Found, 401, 1002);
        var key = ("password-change", user.Id());
        var failures = cache.Get<int>(key);
        Need(failures < 5, 429, 1008);
        ct.ThrowIfCancellationRequested();
        if (Encoding.UTF8.GetByteCount(current) > 72 || !BCryptHash.Verify(current, user.Text("password_hash")))
        {
            // 仅限制改密重试，不影响正常登录或当前会话
            cache.Set(key, failures + 1, TimeSpan.FromMinutes(1));
            throw new Fault(400, 1005);
        }
        cache.Remove(key);
        Need(current != next, 400, 1007);
        ct.ThrowIfCancellationRequested();
        await db.ExecAsync("""
            update sys_user set password_hash=@hash,token_hash=null,expires_at=null where id=@id
            """, new { hash = Encode(next), id = user.Id() });
    }

    internal async Task<object> LoginAsync(Row p)
    {
        var u = await db.OneAsync("""
            select u.*,e.status employeeStatus,coalesce(locked_until>utc_timestamp(),0) locked
            from sys_user u join org_employee e on e.id=u.employee_id where username=@name for update
            """, new { name = p.Text("username") });
        Need(u.Found, 401, 1001);
        Need(u.S("status") == "ACTIVE" && u.S("employeeStatus") == "ACTIVE", 403, 1003);
        Need(u.Int("locked") == 0, 423, 1004);
        var id = u.Id();
        var password = p.Text("password");
        if (u.V("password_hash") == null || Encoding.UTF8.GetByteCount(password) > 72 || !BCryptHash.Verify(password, u.Text("password_hash")))
        {
            var fails = u.V("locked_until") != null ? 1 : u.Int("failed_attempts") + 1;
            await db.ExecAsync("update sys_user set failed_attempts=@fails,locked_until=if(@fails>=5,utc_timestamp()+interval 15 minute,null) where id=@id", new { fails, id });
            await db.CommitAsync();
            throw new Fault(fails >= 5 ? 423 : 401, fails >= 5 ? 1004 : 1001, new { minutes = 15 });
        }
        var token = Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(32));
        await db.ExecAsync("update sys_user set token_hash=@hash,expires_at=utc_timestamp()+interval 8 hour,failed_attempts=0,locked_until=null where id=@id", new { hash = Hash(token), id });
        var user = await ResolveAsync("Bearer " + token);
        List<string> menus = ["today", "calendar", "exceptions", "report", "messages", "profile"];
        if (user.Approver) menus.Add("approval");
        if (user.Global) menus.AddRange(["organization", "settings"]);
        if (user.Role == "SYS_ADMIN") menus.Add("users");
        return new { token, user, user.Role, menus };
    }
}
