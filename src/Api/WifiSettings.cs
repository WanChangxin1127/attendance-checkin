internal sealed class WifiSettings(Store db, Verification verifier)
{
    private const string Fields = "id,ssid,enabled,version";

    private static bool Valid(string name) => name.Length > 0 && name == name.Trim()
        && !name.Any(char.IsControl) && name.EnumerateRunes().Count() <= 64;

    internal static async Task InitializeAsync(Store db, CancellationToken ct)
    {
        var path = Path.Combine(AppContext.BaseDirectory, "db", "wifi.sql");
        await db.ExecAsync(await File.ReadAllTextAsync(path, ct));
        await db.BeginAsync();
        // 同时启动时只允许一个实例导入。空名单也必须留下标记
        try
        {
            await db.ExecAsync("insert into chk_wifi_audit(id,changed_at) values(1,utc_timestamp(3))");
        }
        catch (MySqlException ex) when (ex.Number == 1062)
        {
            await db.CommitAsync();
            return;
        }
        var names = new HashSet<string>(StringComparer.Ordinal);
        var entries = Env("WIFI_ALLOWLIST").Split(',', StringSplitOptions.TrimEntries);
        for (var i = 0; i < entries.Length; i++)
        {
            var ssid = entries[i];
            if (ssid.Length == 0 || !names.Add(ssid)) continue;
            if (!Valid(ssid)) throw new InvalidOperationException($"Invalid WIFI_ALLOWLIST entry #{i + 1}: maximum 64 characters, no control characters.");
            await db.ExecAsync("insert into chk_wifi_network(ssid,enabled) values(@ssid,1)", new { ssid });
        }
        await db.ExecAsync("update chk_wifi_audit set after_value=@snapshot where id=1", new { snapshot = JsonSerializer.Serialize(names) });
        await db.CommitAsync();
    }

    internal async Task<object> ListAsync(Actor user)
    {
        Need(user.Global, 403, 5001);
        return new
        {
            networks = await db.RowsAsync($"select {Fields} from chk_wifi_network order by id"),
            providerConfigured = verifier.WifiConfigured
        };
    }

    internal async Task<IResult> SaveAsync(Actor user, long? id, Row? form, int version, bool confirmLast)
    {
        user.Hr();
        var ssid = form?.V("ssid") as string ?? "";
        if (form != null) Need(Valid(ssid), 422, 4015);
        var enabled = form?.Bool("enabled") ?? false;
        // 串行复核最后一项，防止两名管理员同时停用不同网络时绕过确认
        Need((await db.OneAsync("select id from chk_wifi_audit where id=1 for update")).Found, 503, 9000);
        var before = id == null ? null : await db.OneAsync($"select {Fields} from chk_wifi_network where id=@id", new { id });
        if (before != null)
        {
            Need(before.Found && before.Int("version") == version, 409, 5006);
            if (before.Bool("enabled") && !enabled && !confirmLast)
                Need((await db.OneAsync("select id from chk_wifi_network where enabled=1 and id<>@id limit 1", new { id })).Found, 409, 4017);
        }
        var create = id == null;
        try
        {
            if (form == null)
                await db.ExecAsync("delete from chk_wifi_network where id=@id", new { id });
            else if (create)
                id = await db.InsertAsync("insert into chk_wifi_network(ssid,enabled) values(@ssid,@enabled)", new { ssid, enabled });
            else
                await db.ExecAsync("update chk_wifi_network set ssid=@ssid,enabled=@enabled,version=version+1 where id=@id", new { ssid, enabled, id });
        }
        catch (MySqlException ex) when (ex.Number == 1062) { throw new Fault(409, 4016); }
        await db.ExecAsync("""
            insert into chk_wifi_audit(network_id,actor_id,changed_at,before_value,after_value)
            values(@id,@actor,utc_timestamp(3),@oldValue,@newValue)
            """, new
            {
                id, actor = user.Id,
                oldValue = before == null ? null : JsonSerializer.Serialize(before),
                newValue = form == null ? null : JsonSerializer.Serialize(new { id, ssid, enabled, version = create ? 1 : version + 1 })
            });
        return create ? Results.Json(new { id }, statusCode: 201) : Results.NoContent();
    }

    internal async Task<string> VerifyAsync(long employeeId, string proof, CancellationToken ct)
    {
        Need((await db.OneAsync("select id from chk_wifi_network where enabled=1 limit 1")).Found, 422, 4018);
        var ssid = await verifier.WifiAsync(employeeId, proof, ct);
        // 外部核验期间名单可能已经变化，按返回的原始名称重新检查并锁到打卡提交
        Need(Valid(ssid) && (await db.OneAsync("select id from chk_wifi_network where ssid=@ssid and enabled=1 for share", new { ssid })).Found, 403, 4008);
        return ssid;
    }
}
