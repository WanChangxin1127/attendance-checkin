using StackExchange.Redis;
using System.Data;

internal static class HostSetup
{
    internal static WebApplication Create(string[] args, Action<IServiceCollection>? overrides = null)
    {
        var builder = WebApplication.CreateBuilder(new WebApplicationOptions { Args = args, ContentRootPath = AppContext.BaseDirectory });
        builder.WebHost.UseUrls($"http://{Env("BIND_ADDRESS", "127.0.0.1")}:{Env("PORT", "8080")}");
        builder.WebHost.ConfigureKestrel(k => k.Limits.MaxRequestBodySize = 4 * 1024 * 1024);
        builder.Logging.AddFilter("Microsoft.AspNetCore", LogLevel.Warning);
        builder.Logging.AddFilter("System.Net.Http.HttpClient", LogLevel.Warning);
        var services = builder.Services;
        SqlMapper.AddTypeMap(typeof(DateOnly), DbType.Date);
        var cs = new MySqlConnectionStringBuilder
        {
            Server = Env("DB_HOST", "127.0.0.1"),
            Port = uint.Parse(Env("DB_PORT", "3306")),
            UserID = Env("DB_USER", "attendance"),
            Password = Env("DB_PASSWORD"),
            Database = Env("DB_NAME", "attendance"),
            DateTimeKind = MySqlDateTimeKind.Utc,
            AllowPublicKeyRetrieval = true
        };
        services.AddScoped(_ => new MySqlConnection(cs.ConnectionString));
        services.AddHttpContextAccessor();
        services.AddScoped(sp => new Store(sp.GetRequiredService<MySqlConnection>(), sp.GetRequiredService<IHttpContextAccessor>().HttpContext?.RequestAborted ?? sp.GetRequiredService<IHostApplicationLifetime>().ApplicationStopping));
        services.AddSingleton<IConnectionMultiplexer>(_ => ConnectionMultiplexer.Connect(new ConfigurationOptions
        {
            EndPoints = { { Env("REDIS_HOST", "127.0.0.1"), int.Parse(Env("REDIS_PORT", "6379")) } },
            Password = Env("REDIS_PASSWORD"),
            AbortOnConnectFail = false,
            ConnectTimeout = 500,
            ConnectRetry = 1,
            AsyncTimeout = 400
        }));
        services.AddSingleton<PhotoStore>();
        services.AddHostedService(sp => sp.GetRequiredService<PhotoStore>());
        services.AddSingleton<Cache>().AddSingleton<Clock>().AddSingleton<Verification>();
        services.AddScoped<WifiSettings>();
        services.AddScoped<AttendanceEvents>().AddScoped<Identity>().AddScoped<Organization>().AddScoped<Schedule>().AddScoped<Punches>().AddScoped<Disposition>().AddScoped<Reports>();
        services.AddHttpClient("verification", c => c.Timeout = TimeSpan.FromSeconds(2.5)).ConfigurePrimaryHttpMessageHandler(() => new HttpClientHandler { AllowAutoRedirect = false });
        services.AddMemoryCache();
        services.AddOpenApi();
        services.Configure<RouteHandlerOptions>(o => o.ThrowOnBadRequest = true);
        if (overrides == null) services.AddHostedService<Scheduler>();
        else overrides(services);
        var app = builder.Build();
        app.Use(async (ctx, next) =>
        {
            try { await next(); }
            catch (Exception e) when (!ctx.Response.HasStarted && !ctx.RequestAborted.IsCancellationRequested)
            {
                var fault = e switch
                {
                    Fault f => f,
                    MySqlException { Number: 1062 } => new Fault(409, 9002),
                    FormatException or JsonException or OverflowException or BadHttpRequestException or ArgumentOutOfRangeException => new Fault(400, 9001),
                    _ => new Fault(500, 9000)
                };
                if (fault.Status == 500) app.Logger.LogError("Request failed {Trace} {Cause} {Code} {Stack}", ctx.TraceIdentifier, e.GetType().Name, (e as MySqlException)?.Number, e.StackTrace);
                ctx.Response.StatusCode = fault.Status;
                await ctx.Response.WriteAsJsonAsync(fault.Response(), ctx.RequestAborted);
            }
        });
        if (Directory.Exists(Path.Combine(AppContext.BaseDirectory, "wwwroot")))
        {
            app.UseDefaultFiles();
            app.UseStaticFiles();
            app.MapFallbackToFile("index.html");
        }
        app.MapGet("/actuator/health", async (MySqlConnection conn, Verification face, CancellationToken ct) =>
        {
            await conn.OpenAsync(ct);
            return Results.Ok(new { status = "UP", face = face.State });
        });
        if (Env("OPENAPI_ENABLED") == "true") app.MapOpenApi("/v3/api-docs");
        Routes.Map(app);
        app.MapFallback("/api/{**path}", () => Results.NotFound());
        return app;
    }
    internal static async Task InitializeAsync(WebApplication app, CancellationToken ct)
    {
        await using var scope = app.Services.CreateAsyncScope();
        var conn = scope.ServiceProvider.GetRequiredService<MySqlConnection>();
        await conn.OpenAsync(ct);
        var db = scope.ServiceProvider.GetRequiredService<Store>();
        if (Env("DB_INIT") == "always")
            foreach (var file in new[] { "schema.sql", "data.sql" })
                await db.ExecAsync(await File.ReadAllTextAsync(Path.Combine(AppContext.BaseDirectory, "db", file), ct));
        if ((await db.OneAsync("select id from sys_user where password_hash is null and id between 1 and 6 limit 1")).Found)
        {
            if (Env("DEMO_PASSWORD").Length < 10) throw new InvalidOperationException("Set DEMO_PASSWORD (10 or more characters) for the initial demo accounts.");
            await db.ExecAsync("update sys_user set password_hash=@hash where password_hash is null and id between 1 and 6", new { hash = Encode(Env("DEMO_PASSWORD")) });
        }
        var columns = await db.OneAsync("""
            select count(*) n from information_schema.columns where table_schema=database() and is_nullable='YES'
            and data_type='varchar' and (table_name,column_name,character_maximum_length) in
            (('org_employee','photo_origin',12),('chk_attendance_record','location_name',128),('chk_attendance_record','location_source',24))
            """);
        if (columns.Int("n") != 3) throw new InvalidOperationException("Run database migration 1.3-photo.sql before startup");
        await WifiSettings.InitializeAsync(db, ct);
        app.Services.GetRequiredService<PhotoStore>().Check();
        var face = app.Services.GetRequiredService<Verification>();
        face.Warmup();
        app.Logger.LogInformation("Attendance API initialized. Face mode: {State}", face.State);
    }
}
