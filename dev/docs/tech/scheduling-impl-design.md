# 排班上下文 · 功能实现设计  v1.1  2026-12-19

- **类型**：Core；**错误码号段**：3000–3999

## 1. 包路径

```
domain/scheduling/          ShiftTemplate、Schedule、ShiftSwapRequest、WorkDate、SchedulingErrorCodes
application/scheduling/     CreateShiftTemplateUseCase、BatchScheduleUseCase、SwapShiftUseCase、ShiftQuery
api/scheduling/             ShiftController、ScheduleController、ShiftSwapController
infrastructure/persistence/ SchedShiftTemplateMapper、SchedScheduleMapper、SchedSwapMapper
infrastructure/cache/       ScheduleCache（key = 员工ID + 班次日期）
```

## 2. 关键类职责

- `ShiftTemplate`（聚合根）：持有上下班时间、迟到宽限、早退阈值、跨天标志；`overrides` 考勤组默认值。
- 休息起止成对设置，在班次范围内按实际日期展开。改模板只刷新未来日期的排班，当日已有与历史排班保留 `shift_snapshot`。
- `Schedule`（聚合根）：`employeeId + workDate` 唯一有效；`cancel()` 保留历史。
- `ShiftSwapRequest`（聚合根）：状态机 `PENDING → APPROVED / REJECTED`；批准后更新 `Schedule` 并发布 `排班已变更`。
- `sched_swap_assignment` 保存本部门主管或 HR 的指定目标。本人按班次日期查询候选，提交与批准均复核员工、日期、目标及撤销状态。
- `BatchScheduleUseCase`：按部门/员工批量生成排班，单批 500 人；重复排班覆盖并留痕。
- `ShiftQuery`：暴露 `GetShiftForDate(employeeId, workDate)`，返回应打卡时间与覆盖后的宽限/阈值。

## 3. 持久化与仓储

- 表 `sched_shift_template`、`sched_schedule`（唯一键 `uk_emp_workdate`）、`sched_shift_swap_request`。
- 排班缓存按「员工+日期」精准失效；禁止全量清缓存。
- 事务边界：单条 `Schedule` 或单个 `ShiftSwapRequest` 审批；批量排班按员工分批提交。

## 4. 跨边界

- 上游：组织员工（员工/部门）。
- 下游：打卡、判定经 ACL 读取 `ShiftAssigned { employeeId, workDate, startTime, endTime, lateGraceMin, earlyLeaveThresholdMin, breakStart, breakEnd }`。按实际结束时间和未结算标记分页提供到期候选。
- 调班批准发布 `排班已变更` 事件，判定上下文重算基线。

## 5. 技术组件与测试

- 日历视图前端用 Element Plus Calendar；后端返回班次日期区间数据。
- 测试：批量排班幂等、重复排班覆盖、调班状态流转、缓存失效、跨天日期归属。
