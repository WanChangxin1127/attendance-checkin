# 考勤判定与处置上下文 · 功能实现设计  v1.1  2026-12-19

- **类型**：Core；**错误码号段**：5000–5999

## 1. 包路径

```
domain/disposition/   AttendanceGroup、AttendanceRule、AttendanceException、MakeupRequest、DailyStatistics、DispositionErrorCodes
application/disposition/  ScanDailyUseCase、ApplyMakeupUseCase、ApproveMakeupUseCase、RecomputeDailyService、UpdateGroupSettingsUseCase
api/disposition/      AttendanceGroupController、ExceptionController、MakeupController
infrastructure/persistence/ DispGroupMapper、DispExceptionMapper、DispMakeupMapper、DispDailyStatsMapper
infrastructure/scheduler/   DailyScanJob（@Scheduled）
infrastructure/acl/   AiReminderClient、ScheduleContextAcl、CheckinContextAcl
```

## 2. 关键类职责

- `AttendanceGroup`（聚合根，G1 新增）：持有宽限 10、早退 10、缺卡 120 分钟、围栏 200 米、人脸阈值 0.85、幂等 5 分钟；`updateSettings()` 记录前后值并发布 `考勤组参数已变更`。
- `AttendanceException`（聚合根）：状态 `待判定 → 异常待处理 → 补卡审批中 → 已消除 / 已豁免`。
- `MakeupRequest`（聚合根）：状态机 `PENDING → APPROVED / REJECTED`；批准时调用 `RecomputeDailyService`。
- `RecomputeDailyService`（领域服务）：独立重算入口，供补卡审批、人工修正、规则变更共用；禁止散落逻辑。
- `ScanDailyUseCase`：18:00 日常扫描与到期补扫共用判定入口，按「班次模板 > 考勤组 > 全局默认」取值。以班次日期和实际结束时刻计算下班缺卡截止时间，未到期时跳过该项。
- 到期缺一张记录所缺方向，两张全缺仅记旷工。无排班跳过。首判保存规则快照，换组不改历史，显式修正沿用快照。
- `WorkMinutesCalculator` 将班次和休息时间展开到同一时间线。双卡齐全时计算 max(0, 实退 − 实到 − 重叠休息时长)，按分钟汇总。缺卡时不推算，批准补卡时重算。
- `SiteMessageService` 按员工、异常唯一写入 `disp_site_message`，混元不可用则套用模板。列表和已读操作校验本人，不发外部消息。

## 3. 持久化与仓储

- 表 `disp_attendance_group`、`disp_attendance_rule`、`disp_attendance_exception`、`disp_makeup_request`、`disp_daily_statistics`。
- 参数变更按配置键精准失效缓存；并发修改同组用乐观锁（version 字段）。
- 事务边界：补卡批准内的回写 + 异常消除 + 重算同一事务；扫描按员工分批提交。

## 4. 跨边界

- 上游：排班、打卡、组织员工、考勤组参数。
- 下游：报表消费 `DailyStatistics / AttendanceException`。
- ACL：`AiReminderClient` 生成文案，失败降级本地模板；`ScheduleContextAcl`、`CheckinContextAcl` 读取排班与打卡事实。

## 5. 技术组件与测试

- `DailyScanJob` 读取 `app.scan.cron` 和 `app.scan.due-cron`，分别在北京时间 18:00 和每分钟整分触发。按到期时间分页查找未结算班次，包含上月跨天班次及停机遗漏项。两个入口按员工和班次日期串行处理，已记录的同一异常不再新增或重复提醒。
- 测试：迟到/早退/缺卡/旷工判定、补卡状态流转、重算幂等、参数动态调整即时生效、提醒降级。
