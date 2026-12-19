internal sealed class Fault(int status, int code, object? details = null) : Exception
{
    internal readonly int Status = status;
    internal readonly int Code = code;
    private static readonly Dictionary<string, string> Messages = JsonSerializer.Deserialize<Dictionary<string, string>>(
        File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "messages.json")))!;

    internal object Response()
    {
        var key = Code == 4003 && details != null ? "4003.lowScore" : Code.ToString();
        return new { code = Code, message = Messages.GetValueOrDefault(key, "请求无法完成"), data = details ?? new { } };
    }
}
