# 上下文 PRD：排班（Core）  v1.1  2026-12-19

## 1. 上下文定位与职责边界

- **类型**：Core（核心域）。
- **职责**：定义班次模板、生成与维护排班、处理调班申请，并向打卡与判定上下文提供「某员工某班次日期的应打卡时间」。
- **不做什么**：不写打卡记录、不判定迟到早退、不计算薪资。

## 2. 该上下文的领域事件流

- `班次模板已创建` / `班次模板已修改`：由 HR 维护班次触发。
- `排班已生成`：由日历排班或批量排班命令触发。
- `排班已变更`：由调班批准或 HR 手工调整触发。
- `调班已批准` / `调班已驳回`：由主管/HR 审批触发。

## 3. 用户故事 / 用例

- 作为 HR，我希望配置班次模板并批量排班，以便快速生成全员日历。
- 作为 HR，我希望在日历上调整某天排班，以便处理临时变更。
- 作为员工，我希望发起调班申请，以便换班后考勤按新班次计算。
- 作为主管，我希望审批本部门调班，以便控制排班变更。

## 4. 功能需求清单

### 数据字段

| 实体 | 字段 | 类型 | 说明 |
| --- | --- | --- | --- |
| ShiftTemplate | id | BIGINT | 主键 |
| ShiftTemplate | name | VARCHAR(64) | 班次名称，如「早班」 |
| ShiftTemplate | startTime | TIME | 上班时间 |
| ShiftTemplate | endTime | TIME | 下班时间 |
| ShiftTemplate | lateGraceMin | INT | 迟到宽限分钟 |
| ShiftTemplate | earlyLeaveThresholdMin | INT | 早退阈值分钟 |
| ShiftTemplate | crossDay | BOOLEAN | 是否跨天 |
| ShiftTemplate | workHours | DECIMAL(4,2) | 标准工时 |
| ShiftTemplate | breakStart / breakEnd | TIME | 可选休息区间，成对设置，须处于班次内，跨天按班次时间线解析 |
| Schedule | shiftSnapshot | 快照 | 记录该班次的应到、应退、休息区间与覆盖阈值 |
| SwapAssignment | employeeId / workDate / toShiftId / assignedBy | 员工、日期、目标班次、指定人 | 供申请和审批时校验可选范围 |
| Schedule | id | BIGINT | 主键 |
| Schedule | employeeId | BIGINT | 员工 |
| Schedule | shiftId | BIGINT | 班次模板 |
| Schedule | workDate | DATE | 班次日期（业务日期） |
| Schedule | status | ENUM | ACTIVE / CANCELLED |
| Schedule | source | ENUM | MANUAL / BATCH / SWAP |
| ShiftSwapRequest | id | BIGINT | 主键 |
| ShiftSwapRequest | employeeId | BIGINT | 申请人 |
| ShiftSwapRequest | approverId | BIGINT | 审批人 |
| ShiftSwapRequest | workDate | DATE | 目标班次日期 |
| ShiftSwapRequest | fromShiftId | BIGINT | 原班次 |
| ShiftSwapRequest | toShiftId | BIGINT | 目标班次 |
| ShiftSwapRequest | reason | VARCHAR(255) | 原因 |
| ShiftSwapRequest | status | ENUM | PENDING / APPROVED / REJECTED |

- [FR-SCHED-1] HR 维护模板及休息区间。修改模板保留当日已排和历史班次快照，未来日期排班使用新模板。休息区间越界时拒绝保存。
- [FR-SCHED-2] HR 可在日历上为员工指定某日班次，支持按部门/员工批量排班。
- [FR-SCHED-3] 同一员工同一班次日期只允许一条有效排班；重复排班需覆盖并产生变更记录。
- [FR-SCHED-4] 主管在本部门、HR 在全公司内为员工和班次日期指定可申请的目标班次。员工只能从指定范围申请。无指定项时提示联系主管或 HR。提交和审批时服务端复核指定范围，拒绝越权、已撤销或被篡改的目标。批准后更新排班并失效对应缓存。
- [FR-SCHED-5] 跨天班次归属起始日，跨月班次计入起始月。
- [FR-SCHED-6] 提供 `GetShiftForDate(employeeId, workDate)` 能力供打卡与判定上下文通过 ACL 调用。

## 5. 验收标准

- 正常：批量排班后日历正确显示；员工端能查到当日应打卡时间。
- 异常：重复排班不产生双排班；调班驳回后排班保持原状。
- 边界：跨天班次日期归属正确；调班批准后缓存立即失效，员工端看到新班次。
- 当日已排 09:00–18:00，模板修改为 10:00–19:00 后，当日应退仍为 18:00。员工只能申请主管指定的 A 班，直接提交 B 班被拒，原排班不变。

## 6. 本上下文非功能需求

- 性能：批量排班 500 人 < 2s；班次查询 P95 < 100ms（Redis 缓存）。
- 一致性：排班变更与缓存失效需在同一次用例中完成；失败需补偿重试。
- 审计：所有排班变更记录操作人、时间、前后值。

## 7. 与其他上下文的接口 / 依赖

- 上游：组织员工（员工/部门）。
- 下游：打卡（应打卡时间）、考勤判定与处置（排班基线）。
- 通过 OHS + PL 暴露 `ShiftAssigned { employeeId, workDate, startTime, endTime, lateGraceMin, earlyLeaveThresholdMin }`。

## 8. 确认记录

- [x] G1 第二轮确认跨天班次归属起始日、起始月，见 S-11 和 TC-REP-04。
- [x] 当日已有排班保留原班次快照。
- [x] 员工只能申请主管或 HR 指定的目标班次。
