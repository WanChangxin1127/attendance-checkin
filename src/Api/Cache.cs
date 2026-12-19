using StackExchange.Redis;
internal sealed class Cache(IConnectionMultiplexer redis)
{
    internal async Task<string?> ReadAsync(string key)
    {
        if (!redis.IsConnected) return null;
        try { return (string?)await redis.GetDatabase().StringGetAsync("attendance:v2:" + key); }
        catch (RedisException) { return null; }
    }
    internal void Set(string key, string? value = null)
    {
        if (!redis.IsConnected) return;
        try
        {
            var db = redis.GetDatabase();
            if (value == null) db.KeyDelete("attendance:v2:" + key, StackExchange.Redis.CommandFlags.FireAndForget);
            else db.StringSet("attendance:v2:" + key, value, TimeSpan.FromSeconds(30), flags: StackExchange.Redis.CommandFlags.FireAndForget);
        }
        catch (RedisException) { /* 缓存故障时仍以数据库为准 */ }
    }
}
