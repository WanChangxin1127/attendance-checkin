# 上下文 PRD：考勤判定与处置（Core）  v1.1  2026-12-19

## 1. 上下文定位与职责边界

- **类型**：Core（核心域）。
- **职责**：按规则扫描打卡与排班，判定迟到/早退/缺卡/旷工，处理补卡申请并回写重算，生成智能提醒。
- **不做什么**：不写原始打卡记录、不维护排班、不导出报表。

## 2. 该上下文的领域事件流

- `异常已判定`：每日定时扫描触发。
- `补卡已申请`：员工提交补卡命令触发。
- `补卡已批准` / `补卡已驳回`：主管审批触发。
- `当日统计已重算`：补卡批准或人工修正触发。
- `智能提醒已生成`：异常扫描后调用混元/模板生成提醒文案。

## 3. 用户故事 / 用例

- 作为员工，我希望迟到被自动打标并收到口语化提醒，以便及时知晓异常。
- 作为员工，我希望发起补卡并说明原因，以便修正缺卡。
- 作为主管，我希望审批本部门补卡，以便控制考勤真实性。
- 作为 HR，我希望查看并处理异常列表，以便月末归档。

## 4. 功能需求清单

### 数据字段

| 实体 | 字段 | 类型 | 说明 |
| --- | --- | --- | --- |
| AttendanceRule | id | BIGINT | 主键 |
| AttendanceRule | lateGraceMin | INT | 迟到宽限分钟（可被班次覆盖） |
| AttendanceRule | earlyLeaveThresholdMin | INT | 早退阈值分钟 |
| AttendanceRule | missingPunchWindowMin | INT | 缺卡判定窗口，默认 120 分钟 |
| AttendanceRule | absenteeismEnabled | BOOLEAN | 是否启用旷工判定 |
| AttendanceException | id | BIGINT | 主键 |
| AttendanceException | employeeId | BIGINT | 员工 |
| AttendanceException | workDate | DATE | 班次日期 |
| AttendanceException | type | ENUM | LATE / EARLY_LEAVE / MISSING_PUNCH / ABSENTEEISM |
| AttendanceException | detail | VARCHAR(255) | 说明，如「迟到 12 分钟」 |
| AttendanceException | missingDirection | ENUM | 缺卡必填 IN 或 OUT，旷工为空 |
| AttendanceException | ruleSnapshot | 快照 | 首次判定所用的组、版本和阈值，供历史追溯 |
| SiteMessage | employeeId / exceptionId | BIGINT | 本人和关联异常，同一异常只提醒一次 |
| SiteMessage | body / createdAt / readAt | 文本 / 时间 | 消息内容、创建和阅读时间，未读时 readAt 为空 |
| AttendanceException | sourceRecordId | BIGINT | 关联打卡记录，可空 |
| AttendanceException | handled | BOOLEAN | 是否已处置 |
| AttendanceException | handleType | ENUM | MAKEUP_APPROVED / WAIVED / NONE |
| MakeupRequest | id | BIGINT | 主键 |
| MakeupRequest | employeeId | BIGINT | 申请人 |
| MakeupRequest | workDate | DATE | 目标班次日期 |
| MakeupRequest | targetTime | DATETIME | 申请补录的时间 |
| MakeupRequest | reason | VARCHAR(255) | 原因 |
| MakeupRequest | evidenceUrl | VARCHAR(255) | 附件地址，可空 |
| MakeupRequest | approverId | BIGINT | 审批人 |
| MakeupRequest | status | ENUM | PENDING / APPROVED / REJECTED |
| DailyStatistics | employeeId | BIGINT | 员工 |
| DailyStatistics | workDate | DATE | 班次日期 |
| DailyStatistics | result | ENUM | NORMAL / ABNORMAL |
| DailyStatistics | workMinutes | INT | 当日有效工时 |
| AttendanceGroup | id | BIGINT | 主键 |
| AttendanceGroup | name | VARCHAR(64) | 考勤组名称 |
| AttendanceGroup | lateGraceMin | INT | 迟到宽限分钟 |
| AttendanceGroup | earlyLeaveThresholdMin | INT | 早退阈值分钟 |
| AttendanceGroup | missingPunchWindowMin | INT | 缺卡判定窗口分钟 |
| AttendanceGroup | geofenceRadiusMeters | INT | 围栏半径（打卡上下文读取） |
| AttendanceGroup | faceScoreThreshold | DECIMAL(5,4) | 人脸相似度阈值（打卡上下文读取） |
| AttendanceGroup | idempotencyWindowMin | INT | 幂等窗口分钟（打卡上下文读取） |
| AttendanceGroup | isDefault | BOOLEAN | 是否默认考勤组 |

- [FR-DISP-1] HR 可配置全局考勤规则，班次模板中的宽限/阈值优先于全局规则。
- [FR-DISP-2] 18:00 扫描已满足条件的异常。按实际班次结束时间加缺卡窗口（默认 120 分钟）补判，包含跨天班次。到期前不判缺卡或旷工。到期后按有效打卡和批准补卡的方向判断，只有上班卡记缺下班卡，只有下班卡记缺上班卡，两张都缺仅记一次旷工。无排班不参与判定。
- [FR-DISP-3] 异常列表支持按员工、部门、日期、类型筛选；主管仅可见本部门。
- [FR-DISP-4] 员工可发起补卡申请，指定班次日期、补录时间与原因；同一异常仅允许一条处理中的补卡申请。
- [FR-DISP-5] 主管/HR 审批补卡：批准后回写打卡记录、消除异常并调用 `recomputeDaily`；驳回则异常保持待处理。
- [FR-DISP-6] `recomputeDaily` 为独立领域服务，供补卡审批、人工修正、规则变更共用，禁止逻辑散落。
- [FR-DISP-7] 仅向异常所属员工发站内消息，支持查看和标记已读。扫描重跑不重复发送，混元不可用时使用本地模板。不接入企业微信、短信等外部推送。
- [FR-DISP-8] 异常原因自动归类为延伸点，本期只预留接口，不接生产流量。
- [FR-DISP-9] HR 可维护考勤组：新增、重命名、设置宽限/阈值/围栏半径/人脸阈值/幂等窗口，并可指定默认考勤组。
- [FR-DISP-10] 员工归属考勤组（默认组兜底）；HR 可在设置页动态调整考勤组参数，保存后即时生效，并按配置键精准失效缓存。参数覆盖优先级：班次模板 > 考勤组 > 全局默认。 换组仅影响新判定，已判定历史不自动重算。补卡等显式修正按原班次和判定规则快照重算。
- [FR-DISP-11] 以有效上下班时间差减去与班次休息区间重叠的分钟数，最低为零。上下班时间不齐时不推算缺失工时，补卡获批后重算。

## 5. 验收标准

- 正常：9:12 打卡（宽限 10 分钟）生成「迟到 12 分钟」异常；补卡批准后异常消除且统计重算。
- 异常：18:00 下班，19:59 不标缺卡，20:00 仅缺上班卡记 IN、仅缺下班卡记 OUT、全缺只记一次旷工。重复扫描不增加异常和站内提醒。其他员工不可查看或标记该消息。
- 边界：跨天班次按班次日期判定；同一异常重复发起补卡被拒绝；并发审批同一次补卡只生效一次。
- 配置：考勤组参数调整后立即影响新打卡/判定；调整前后的异常判定结果可追溯；未归属员工使用默认考勤组。
- 换组：原组按 10 分钟宽限已判定 09:12 迟到，切换至 15 分钟宽限组后历史异常保留，无班次覆盖时后续同样的打卡不判迟到。
- 工时：09:00–18:00、休息 12:00–13:00 计 480 分钟，若 11:30 提前下班只计 150 分钟，不能再扣午休。

## 6. 本上下文非功能需求

- 性能：单次异常扫描（千级员工）< 30s；异常列表查询 P95 < 500ms。
- 一致性：补卡批准 → 回写 → 重算在同一事务边界；定时扫描失败支持重跑且幂等。
- 审计：所有异常处置与考勤组参数变更记录操作人、时间、前后状态。
- 配置热更新：参数变更需精准失效对应缓存，禁止全量清缓存；并发修改同一考勤组按乐观锁处理。
- 合规：提醒文案不暴露他人考勤信息；混元调用只传脱敏后的异常摘要。

## 7. 与其他上下文的接口 / 依赖

- 上游：排班（排班基线）、打卡（打卡记录事件）、组织员工（部门归属）。
- 下游：报表（考勤结果）。
- ACL：混元大模型 / 本地模板生成提醒文案。
- OHS：暴露异常列表、补卡审批接口给前端。

## 8. 确认记录

- [x] 考勤组初始参数已确认（宽限 10 分钟、早退 10 分钟、缺卡 120 分钟、围栏 200 米、人脸阈值 0.85、幂等 5 分钟）。
- [x] 仅发送本人站内消息。
- [x] 换组仅影响新判定，保留历史结果。
