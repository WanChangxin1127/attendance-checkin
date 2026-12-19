using System.Text.RegularExpressions;

// 文件使用不可变版本目录。数据库只发布已写完整的版本，未知提交结果交由清理任务核对
internal sealed class PhotoStore(IServiceScopeFactory scopes, ILogger<PhotoStore> log) : BackgroundService
{
    private readonly string root = Path.GetFullPath(Env("MANAGED_PHOTO_STORE",
        Path.Combine(GetFolderPath(SpecialFolder.LocalApplicationData), "IdeasBuild", "attendance-photos")));
    private readonly string legacy = Env("PHOTO_STORE");

    internal void Check()
    {
        Directory.CreateDirectory(root);
        if (new DirectoryInfo(root).LinkTarget != null || (legacy.Length > 0 &&
            Path.GetFullPath(legacy).TrimEnd(Path.DirectorySeparatorChar).Equals(root.TrimEnd(Path.DirectorySeparatorChar), StringComparison.OrdinalIgnoreCase)))
            throw new InvalidOperationException("Invalid photo storage root");
        var probe = Path.Combine(root, Guid.NewGuid().ToString("N"));
        File.WriteAllText(probe, "ok");
        File.Move(probe, probe + ".check");
        if (File.ReadAllText(probe + ".check") != "ok") throw new IOException("Photo store not readable");
        File.Delete(probe + ".check");
    }

    private FileInfo? Locate(long emp, Row row, bool thumb)
    {
        string key = row.S("photo_ref");
        bool managed = row.S("photo_origin") == "MANAGED";
        if (!Regex.IsMatch(key, @"\A[A-Za-z0-9_-]{1,100}\z") || (!managed && (legacy.Length == 0 || row.S("photo_origin") != ""))) return null;
        var folder = new DirectoryInfo(Path.Combine(managed ? root : legacy, emp.ToString()));
        if (!folder.Exists || folder.LinkTarget != null) return null;
        if (managed) folder = new DirectoryInfo(Path.Combine(folder.FullName, key));
        if (!folder.Exists || folder.LinkTarget != null) return null;
        var file = new FileInfo(Path.Combine(folder.FullName, managed ? (thumb ? "thumb.jpg" : "photo.jpg") : key + ".img"));
        return file.Exists && file.LinkTarget == null && file.Length > 0 && file.Length <= (managed ? 8000000 : 2250000) ? file : null;
    }

    internal string Status(long emp, Row row, bool inspect = false)
    {
        if (row.S("photo_ref") == "") return "NONE";
        try
        {
            if (Locate(emp, row, false) == null) return "UNAVAILABLE";
            if (inspect)
            {
                var image = Read(emp, row, false);
                try { CryptographicOperations.ZeroMemory(PhotoImage.Normalize(image, 96, 2007)); }
                finally { CryptographicOperations.ZeroMemory(image); }
            }
            return "AVAILABLE";
        }
        catch (Exception ex) when (ex is Fault or IOException or UnauthorizedAccessException) { return "UNAVAILABLE"; }
    }

    internal byte[] Read(long emp, Row row, bool thumb)
    {
        try
        {
            var file = Locate(emp, row, thumb) ?? throw new Fault(404, 2007);
            return File.ReadAllBytes(file.FullName);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { throw new Fault(404, 2007); }
    }

    internal async Task<string> SaveAsync(long emp, byte[] image, byte[] thumb, CancellationToken ct)
    {
        var key = Guid.NewGuid().ToString("N");
        try
        {
            var parent = Directory.CreateDirectory(Path.Combine(root, emp.ToString()));
            Need(parent.LinkTarget == null, 503, 2006);
            var temp = Directory.CreateDirectory(Path.Combine(parent.FullName, key + ".tmp"));
            await File.WriteAllBytesAsync(Path.Combine(temp.FullName, "photo.jpg"), image, ct);
            await File.WriteAllBytesAsync(Path.Combine(temp.FullName, "thumb.jpg"), thumb, ct);
            Directory.Move(temp.FullName, Path.Combine(parent.FullName, key));
            return key;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { throw new Fault(503, 2006); }
    }

    internal void Retire(long emp, string key)
    {
        if (!Guid.TryParseExact(key, "N", out _)) return;
        try
        {
            var parent = new DirectoryInfo(Path.Combine(root, emp.ToString()));
            if (parent.LinkTarget != null) return;
            foreach (var name in new[] { key, key + ".tmp" })
            {
                var folder = new DirectoryInfo(Path.Combine(parent.FullName, name));
                if (!folder.Exists || folder.LinkTarget != null) continue;
                foreach (var file in new[] { "photo.jpg", "thumb.jpg" })
                    File.Delete(Path.Combine(folder.FullName, file));
                folder.Delete();
            }
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        { log.LogWarning("Photo cleanup postponed for employee {Employee}", emp); }
    }

    /// <summary>
    /// 定期核对数据库引用并重试孤立文件清理
    /// </summary>
    /// <param name="stoppingToken">应用停止信号</param>
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var tick = new PeriodicTimer(TimeSpan.FromMinutes(10));
        while (await tick.WaitForNextTickAsync(stoppingToken))
        {
            try
            {
                await CleanupAsync(stoppingToken);
            }
            catch (Exception ex) when (!stoppingToken.IsCancellationRequested)
            { log.LogWarning("Photo cleanup failed: {Reason}", ex.GetType().Name); }
        }
    }

    internal async Task CleanupAsync(CancellationToken stoppingToken)
    {
        using var scope = scopes.CreateScope();
        var conn = scope.ServiceProvider.GetRequiredService<MySqlConnection>();
        await conn.OpenAsync(stoppingToken);
        var db = scope.ServiceProvider.GetRequiredService<Store>();
        foreach (var folder in new DirectoryInfo(root).EnumerateDirectories())
        {
            if (!long.TryParse(folder.Name, out var emp) || folder.Name != emp.ToString() || folder.LinkTarget != null) continue;
            foreach (var dir in folder.EnumerateDirectories())
            {
                if (dir.LinkTarget != null || dir.LastWriteTimeUtc > DateTime.UtcNow.AddHours(-1)) continue;
                var key = dir.Name.EndsWith(".tmp") ? dir.Name[..^4] : dir.Name;
                if (!Guid.TryParseExact(key, "N", out _)) continue;
                var row = await db.OneAsync("select photo_ref from org_employee where id=@emp", new { emp });
                if (row.S("photo_ref") != key) Retire(emp, key);
            }
        }
    }
}
