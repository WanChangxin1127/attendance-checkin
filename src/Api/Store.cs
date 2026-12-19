using System.Data;
internal sealed class Store(MySqlConnection conn, CancellationToken ct)
{
    private MySqlTransaction? tx;
    internal readonly List<Action> AfterCommit = [];
    internal Func<CancellationToken, Task>? RefreshAsync { get; set; }
    internal bool Writing => tx != null;
    internal async Task BeginAsync() => tx = await conn.BeginTransactionAsync(IsolationLevel.ReadCommitted, ct);
    internal async Task CommitAsync()
    {
        if (tx != null) { await tx.CommitAsync(ct); await tx.DisposeAsync(); tx = null; }
        foreach (var action in AfterCommit) action();
        AfterCommit.Clear();
        if (RefreshAsync != null) { var refresh = RefreshAsync; RefreshAsync = null; await refresh(ct); }
    }
    internal CommandDefinition Command(string sql, object? args = null) => new(sql, args, tx, cancellationToken: ct);
    internal Task<int> ExecAsync(string sql, object? args = null) => conn.ExecuteAsync(Command(sql, args));
    internal Task<long> InsertAsync(string sql, object args) => conn.ExecuteScalarAsync<long>(Command(sql + "; select last_insert_id()", args));
    internal async Task<Row> OneAsync(string sql, object? args = null) => (await RowsAsync(sql, args)).FirstOrDefault() ?? new Row();
    internal async Task<List<Row>> RowsAsync(string sql, object? args = null)
    {
        await using var r = await conn.ExecuteReaderAsync(Command(sql, args));
        var rows = new List<Row>();
        var names = Enumerable.Range(0, r.FieldCount).Select(r.GetName).ToArray();
        var dates = Enumerable.Range(0, r.FieldCount).Select(i => r.GetDataTypeName(i).Equals("DATE", StringComparison.OrdinalIgnoreCase)).ToArray();
        while (await r.ReadAsync(ct))
        {
            var row = new Row();
            for (var i = 0; i < names.Length; i++)
                row[names[i]] = r.IsDBNull(i) ? null : dates[i] ? DateOnly.FromDateTime(r.GetDateTime(i)) : r.GetValue(i);
            rows.Add(row);
        }
        return rows;
    }
}
