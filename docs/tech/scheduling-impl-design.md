# 排班上下文 · 功能实现设计  v1.2  2026-12-19

- **类型**：Core；**错误码号段**：3000–3999

## 1. 代码入口

`src/Api/Routes.cs` 映射 HTTP 接口，主要实现为 Schedule、Shift、Cache 和 AttendanceEvents。

## 2. 业务规则与数据

sched_shift_template 记录时段与可选休息区间。批量排班最多 500 人、31 天，按员工与日期去重，写 sched_schedule 快照及审计。修改模板仅同步未来排班。

调班审批先锁定待处理申请，核对部门、原排班与指定目标。通过后更新快照、失效缓存，对已开始的班次触发重算。跨夜窗口依据起始日期与结束时刻计算。

## 3. 回归验证

test/n6/identity.cjs、disposition.cjs 和 performance.cjs 验证权限、撤销、跨天、批量和缓存一致性。
