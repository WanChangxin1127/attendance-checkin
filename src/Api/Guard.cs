internal static class Guard
{
    internal static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);
    internal static string Env(string key, string fallback = "") => GetEnvironmentVariable(key) ?? fallback;
    internal static void Need(bool ok, int status = 400, int code = 9001, object? data = null)
    {
        if (!ok) throw new Fault(status, code, data);
    }
    internal static DateOnly Day(string value) => DateOnly.ParseExact(value, "yyyy-MM-dd", CultureInfo.InvariantCulture);
    internal static DateOnly Month(string value) => Day(value + "-01");
    internal static string Iso(this DateOnly day) => day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
    internal static DateTime Utc(this DateTime local) => DateTime.SpecifyKind(local.AddHours(-8), DateTimeKind.Utc);
    internal static DateTime Local(this DateTime utc) => DateTime.SpecifyKind(utc.AddHours(8), DateTimeKind.Unspecified);
    internal static string Hash(string token) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(token)));
    internal static bool ValidPasswordLength(string password) =>
        password.Length >= 10 && Encoding.UTF8.GetByteCount(password) <= 72;
    internal static string Encode(string password)
    {
        Need(ValidPasswordLength(password));
        return BCryptHash.HashPassword(password, 10);
    }
}
