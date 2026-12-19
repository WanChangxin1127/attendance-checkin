// 仅用于请求边界、SQL 投影和已有 JSON 快照，字段名保留原接口的大小写
internal sealed class Row : Dictionary<string, object?>
{
    internal static Row Parse(string raw)
    {
        var result = JsonSerializer.Deserialize<Row>(raw) ?? throw new Fault(400, 9001);
        foreach (var (key, item) in result)
            if (item is JsonElement e)
                result[key] = e.ValueKind switch
                {
                    JsonValueKind.True => true,
                    JsonValueKind.False => false,
                    JsonValueKind.String => e.GetString(),
                    JsonValueKind.Number => e.GetDecimal(),
                    _ => e
                };
        return result;
    }
    internal object? V(string key) => this.GetValueOrDefault(key);
    internal string S(string key) => Convert.ToString(V(key), CultureInfo.InvariantCulture)?.Trim() ?? "";
    internal string Text(string key)
    {
        var value = S(key);
        Need(value.Length is > 0 and <= 255);
        return value;
    }
    internal int Int(string key) => int.Parse(Text(key), CultureInfo.InvariantCulture);
    internal long Id(string key = "id")
    {
        var id = long.Parse(Text(key), CultureInfo.InvariantCulture);
        Need(id > 0);
        return id;
    }
    internal long? Optional(string key) => V(key) == null ? null : Id(key);
    internal double Number(string key)
    {
        var value = double.Parse(Text(key), CultureInfo.InvariantCulture);
        Need(double.IsFinite(value));
        return value;
    }
    internal bool Bool(string key) => V(key) is bool b ? b : throw new Fault(400, 9001);
    internal DateOnly Date(string key = "workDate") => V(key) is DateOnly day ? day : Day(Text(key));
    internal DateTime Time(string key) => (DateTime)V(key)!;
    internal bool Found => Count > 0;
}
