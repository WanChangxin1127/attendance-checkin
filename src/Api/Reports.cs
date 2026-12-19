using MiniExcelLibs;

internal sealed class Reports(Store db, MySqlConnection conn, ILogger<Reports> log)
{
    internal async Task<long> RefreshAsync(DateOnly start)
    {
        var month = start.Iso()[..7];
        try
        {
            await db.ExecAsync("insert ignore into rep_monthly_report(month,department_id,status,need_recompute) values(@month,0,'GENERATING',1)", new { month });
            var row = await db.OneAsync("select * from rep_monthly_report where month=@month and department_id=0 for update", new { month });
            var id = row.Id();
            if (row.V("need_recompute") is false && row.S("status") == "READY") return id;
            await db.ExecAsync("delete from rep_report_detail where report_id=@id", new { id });
            await db.ExecAsync("""
                insert into rep_report_detail(report_id,employee_id,work_days,work_minutes,late_times,early_times,missing_times,absent_days,exception_count)
                select @id,d.employee_id,sum(d.work_days),sum(d.work_minutes),sum(coalesce(x.late,0)),sum(coalesce(x.early,0)),
                sum(coalesce(x.missing,0)),sum(coalesce(x.absent,0)),sum(coalesce(x.total,0))
                from disp_daily_statistics d left join (
                select employee_id,work_date,sum(type='LATE') late,sum(type='EARLY_LEAVE') early,sum(type='MISSING_PUNCH') missing,
                sum(type='ABSENTEEISM') absent,count(*) total from disp_attendance_exception where handled=0 and work_date>=@start and work_date<@end
                group by employee_id,work_date) x on d.employee_id=x.employee_id and d.work_date=x.work_date
                where d.work_date>=@start and d.work_date<@end group by d.employee_id
                """, new { id, start, end = start.AddMonths(1) });
            Need(await db.ExecAsync("update rep_monthly_report set generated_at=utc_timestamp(),status='READY',need_recompute=0 where id=@id and revision=@version", new { id, version = row.Int("revision") }) == 1, 503, 6007);
            return id;
        }
        catch (MySqlException ex)
        {
            log.LogError("Report refresh failed for {Month}: {Code}", month, ex.Number);
            throw new Fault(503, 6007);
        }
    }
    private static string Filter(Actor a) => $"""
         from rep_report_detail r join org_employee e on r.employee_id=e.id join org_department d on e.department_id=d.id
         where r.report_id=@id and {a.Scope} and (@dept is null or d.id=@dept) order by e.id
        """;
    internal async Task<Row> MonthlyAsync(Actor a, DateOnly start, long? dept)
    {
        if (dept != null) a.Approve(dept.Value, 6001);
        var id = await RefreshAsync(start);
        var r = await db.OneAsync("select generated_at generatedAt,need_recompute needRecompute,status from rep_monthly_report where id=@id", new { id });
        r["rows"] = await db.RowsAsync("""
            select e.id,e.emp_no empNo,e.name,d.name department,r.work_days workDays,r.work_minutes workMinutes,r.late_times lateTimes,
            r.early_times earlyTimes,r.missing_times missingTimes,r.absent_days absentDays,r.exception_count exceptionCount
            """ + Filter(a), new { id, dept });
        return r;
    }
    internal async Task<IResult> ExportAsync(Actor a, DateOnly start, long? dept, CancellationToken ct)
    {
        Need(a.Global, 403, 6001);
        var id = await RefreshAsync(start);
        var sql = """
            select e.emp_no 工号,e.name 姓名,d.name 部门,r.work_days 出勤天数,r.work_minutes `工时（分钟）`,r.late_times 迟到次数,
            r.early_times 早退次数,r.missing_times 缺卡次数,r.absent_days 旷工天数,r.exception_count 异常总数
            """ + Filter(a);
        // 流式读取，临时文件随响应关闭而删除，避免整份报表常驻内存
        var file = new FileStream(Path.Combine(Path.GetTempPath(), Path.GetRandomFileName()), FileMode.CreateNew, FileAccess.ReadWrite, FileShare.None, 65536, FileOptions.DeleteOnClose);
        try
        {
            await using var reader = await conn.ExecuteReaderAsync(db.Command(sql, new { id, dept }));
            await MiniExcel.SaveAsAsync(file, reader, sheetName: "月度考勤", cancellationToken: ct);
            file.Position = 0;
            return Results.File(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", $"attendance-{start:yyyy-MM}.xlsx");
        }
        catch (Exception ex)
        {
            await file.DisposeAsync();
            ct.ThrowIfCancellationRequested();
            log.LogError("Excel export failed: {Cause}", ex.GetType().Name);
            throw new Fault(500, 6002);
        }
    }
}
