# 报表上下文 · 功能实现设计  v1.2  2026-12-19

- **类型**：Supporting；**错误码号段**：6000–6999

## 1. 代码入口

`src/Api/Routes.cs` 映射 HTTP 接口，主要实现为 Reports、Scheduler 和 MiniExcel。

## 2. 业务规则与数据

按班次日期归月。月初 00:05 生成上月快照，查询或导出前锁定 rep_monthly_report，按 revision 刷新 rep_report_detail。失败回滚并返回 6007。

按当前组织与权限过滤。仅 HR 和系统管理员可导出。用数据库读取器流式写入 Excel，工号、姓名、部门为文本，其余七列为数值。响应完成时删除临时文件。

## 3. 回归验证

test/n6/report.cjs 和 performance.cjs 验证权限、跨部门调动、刷新失败、中文表头、数值列与万行导出。
