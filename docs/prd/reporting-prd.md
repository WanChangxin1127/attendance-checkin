# 上下文 PRD：报表（Supporting）  v1.1  2026-12-19

## 1. 上下文定位与职责边界

- **类型**：Supporting（支撑域）。
- **职责**：按人/部门汇总月度出勤数据，提供查询与 Excel 流式导出。
- **不做什么**：不生成异常、不审批补卡、不修改原始打卡记录。

## 2. 该上下文的领域事件流

- `月度报表已生成`：由月末定时任务或 HR 手动触发。
- `报表已重算`：由补卡批准/异常豁免触发的重算事件消费后产生。
- `报表已导出`：由 HR 导出命令触发。

## 3. 用户故事 / 用例

- 作为 HR，我希望月末生成月度报表并导出 Excel，以便归档。
- 作为主管，我希望查看本部门月度出勤汇总，以便了解团队考勤情况。
- 作为员工，我希望查看本人月度出勤与异常次数，以便核对。

## 4. 功能需求清单

### 数据字段

| 实体 | 字段 | 类型 | 说明 |
| --- | --- | --- | --- |
| MonthlyReport | id | BIGINT | 主键 |
| MonthlyReport | month | CHAR(7) | 统计月份 YYYY-MM |
| MonthlyReport | departmentId | BIGINT | 部门维度，可空表示全公司 |
| MonthlyReport | generatedAt | DATETIME | 生成时间（UTC） |
| MonthlyReport | status | ENUM | GENERATING / READY / FAILED |
| MonthlyReport | needRecompute | BOOLEAN | 快照需要刷新，刷新成功才清除 |
| ReportDetail | id | BIGINT | 主键 |
| ReportDetail | reportId | BIGINT | 所属报表 |
| ReportDetail | employeeId | BIGINT | 员工 |
| ReportDetail | workDays | INT | 出勤天数 |
| ReportDetail | lateTimes | INT | 迟到次数 |
| ReportDetail | earlyTimes | INT | 早退次数 |
| ReportDetail | missingTimes | INT | 缺卡次数 |
| ReportDetail | absentDays | INT | 旷工天数 |
| ReportDetail | workMinutes | INT | 累计工时（分钟） |
| ReportDetail | exceptionCount | INT | 异常总次数 |

- [FR-REPORT-1] 月末生成快照，按人和当前部门汇总出勤、异常和已扣除班次休息时间的日工时。月报直接累加有效分钟，不重复扣休息时间。
- [FR-REPORT-2] 报表数据来自考勤判定与处置上下文的 `DailyStatistics / AttendanceException`，不直接读打卡表。
- [FR-REPORT-3] HR 可按员工或部门查询月报；主管限本部门；员工仅本人。
- [FR-REPORT-4] HR 使用 EasyExcel 流式导出。表头使用中文，天数、次数和工时使用数值单元格，不生成公式列。
- [FR-REPORT-5] 补卡获批、异常豁免、跨月班次结算或部门调动等影响汇总的变化，标记受影响的快照需重算。查询时展示刷新状态，严格按当前组织检查数据权限。重新生成或导出前先刷新，失败时提示重试，禁止导出过期数据。

## 5. 验收标准

- 正常：月末生成 12 月报表，员工出勤天数、迟到次数、工时与原始记录一致；Excel 可正常打开。
- 异常：报表生成失败标记 FAILED 并可重试；无数据月份生成空报表而非报错。
- 边界：跨天班次按班次日期计入起始月；1 万行级导出不 OOM；数据权限隔离正确。
- 快照：12 月 31 日夜班次月完成结算后标记 12 月需重算。导出前刷新，核对中文表头、数值单元格与日统计合计，无公式。模拟刷新失败时无旧文件输出。

## 6. 本上下文非功能需求

- 性能：报表生成（千级员工）< 10s；导出 P95 < 3s（1 万行级）。
- 一致性：报表最终一致，允许短暂滞后；重算触发后必须在导出前完成。
- 安全：导出文件含权限标识，禁止越权下载他人数据。
- 可观测：生成/导出记录耗时、行数、操作人。

## 7. 与其他上下文的接口 / 依赖

- 上游：考勤判定与处置（考勤结果）、组织员工（部门归属）。
- 下游：无（终端上下文）。
- OHS：暴露 `GET /api/report/monthly` 与导出接口。

## 8. 确认记录

- [x] 按班次配置扣除休息时间。
- [x] 月末快照，变更标记重算，导出前刷新。
- [x] 导出使用中文表头，见 T-15 和 S-18。
- [x] 统计字段导出为数值，不含公式列。
