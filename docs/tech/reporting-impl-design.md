# 报表上下文 · 功能实现设计  v1.1  2026-12-19

- **类型**：Supporting；**错误码号段**：6000–6999

## 1. 包路径

```
domain/reporting/           MonthlyReport、ReportDetail、ReportStatus、ReportingErrorCodes
application/reporting/      GenerateMonthlyReportUseCase、QueryReportUseCase、ExportReportUseCase、ReportRecomputeHandler
api/reporting/              ReportController、MonthlyReportResponse
infrastructure/persistence/ RepMonthlyReportMapper、RepReportDetailMapper
infrastructure/export/      EasyExcelExporter
```

## 2. 关键类职责

- `MonthlyReport`（聚合根）：`month + departmentId` 唯一；状态 `GENERATING / READY / FAILED`。
- `ReportDetail`（实体）：按员工汇总出勤天数、异常次数、工时。
- `GenerateMonthlyReportUseCase`：从判定上下文读取 `DailyStatistics / AttendanceException`，不直接读打卡表。
- `ReportRecomputeHandler` 在补卡、豁免、跨月结算及调部门后标记受影响快照并递增 revision。调动同时处理原部门和新部门，展示时按当前部门鉴权。月末按日统计累加有效分钟，不再次扣休息时间。
- `ExportReportUseCase`：EasyExcel 流式写出，禁止一次性加载全部行到内存。

## 3. 持久化与仓储

- 表 `rep_monthly_report`、`rep_report_detail`；索引 `uk_month_dept`、`idx_report_emp`。
- 查询返回生成时间和需重算标记。导出前刷新受影响月份，按版本条件更新，刷新期间又有变更时重新读取。刷新失败返回 6007，写文件头前中止。
- 仓储只返回领域对象；Excel 行模型是 DTO，仅在导出层构造。

## 4. 跨边界

- 上游：考勤判定与处置（结果）、组织员工（部门归属）。
- 下游：无（终端上下文）。
- OHS：`GET /api/report/monthly` 与 `/export`；权限按角色过滤（本人/本部门/全公司）。

## 5. 技术组件与测试

- EasyExcel 流式写出，使用中文表头。工时、次数、天数写数值单元格，无公式列。
- 测试：月度汇总口径、跨天计入起始月、权限隔离、1 万行导出不 OOM、失败重试。
