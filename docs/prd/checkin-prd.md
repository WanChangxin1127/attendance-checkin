# 上下文 PRD：打卡（Core）  v1.2  2026-12-19

## 1. 上下文定位与职责边界

- **类型**：Core（核心域）。
- **职责**：接收员工打卡请求，完成位置围栏校验、人脸核身与幂等控制，写入打卡记录并向判定上下文宣告事实。
- **不做什么**：不判定迟到/早退，不审批补卡，不生成报表。

## 2. 该上下文的领域事件流

- `打卡已提交`：由员工 `提交打卡` 命令触发。
- `位置围栏校验已通过` / `位置围栏校验已拒绝`：由围栏校验触发。
- `人脸核身已通过` / `人脸核身已降级`：由人脸 ACL 调用结果触发。
- `打卡幂等命中`：同方向同方式在窗口内重试，返回首次结果。同方向换方式重打则拒绝，两者均不再发布 `打卡已提交`。

## 3. 用户故事 / 用例

- 作为员工，我希望在公司范围内用 GPS/WiFi/人脸任一方式打卡，以便快速完成考勤。
- 作为员工，我希望异地打卡被拦截并看到明确提示，以便知道防作弊规则生效。
- 作为员工，我希望核身服务故障时仍可通过 GPS 或可信 WiFi 完成打卡。
- 作为 HR，我希望看到打卡方式与校验结果，以便追溯异常。

## 4. 功能需求清单

### 数据字段

| 实体 | 字段 | 类型 | 说明 |
| --- | --- | --- | --- |
| AttendanceRecord | id | BIGINT | 主键 |
| AttendanceRecord | employeeId | BIGINT | 员工 |
| AttendanceRecord | workDate | DATE | 班次日期 |
| AttendanceRecord | checkTime | DATETIME | UTC 时间戳 |
| AttendanceRecord | checkType | ENUM | GPS / WIFI / FACE |
| AttendanceRecord | direction | ENUM | IN 上班、OUT 下班，提交必填，独立于打卡方式 |
| 打卡请求 | earlyOutConfirmed | BOOLEAN | 提前下班确认标记，服务端按实际提交时间重新核算 |
| AttendanceRecord | latitude | DECIMAL(10,7) | 纬度，GPS 时必填 |
| AttendanceRecord | longitude | DECIMAL(10,7) | 经度，GPS 时必填 |
| AttendanceRecord | locationName | VARCHAR(128) | 位置描述 |
| AttendanceRecord | wifiSsid | VARCHAR(64) | 仅可信网络校验可用，手填名称不能作为证明 |
| AttendanceRecord | faceScore | DECIMAL(5,4) | 相似度分数，人脸打卡时必填 |
| AttendanceRecord | deviceId | VARCHAR(64) | 设备标识 |
| AttendanceRecord | status | ENUM | VALID / REJECTED / DEGRADED |
| AttendanceRecord | idempotencyKey | VARCHAR(128) | 幂等键 |
| GeofenceConfig | id | BIGINT | 主键 |
| GeofenceConfig | officeName | VARCHAR(64) | 办公点名称 |
| GeofenceConfig | latitude | DECIMAL(10,7) | 中心纬度 |
| GeofenceConfig | longitude | DECIMAL(10,7) | 中心经度 |
| GeofenceConfig | radiusMeters | INT | 允许半径（米），配置化 |
| FaceVerificationResult | score | DECIMAL(5,4) | 相似度 |
| FaceVerificationResult | passed | BOOLEAN | 是否通过 |
| FaceVerificationResult | livenessPassed | BOOLEAN | 活体是否通过 |
| FaceVerificationResult | traceId | VARCHAR(64) | 核身调用追踪 ID |

- [FR-CHK-1] 上班区显示应到时间、迟到宽限、实到时间与状态，下班区显示应退时间、早退阈值、实退时间与状态。分别提供「上班打卡」「下班打卡」操作，提交时明确 IN 或 OUT。
- [FR-CHK-2] 支持 GPS、WiFi 和人脸打卡。服务端先校验员工状态和有效排班，含前一日起始的跨天班次。无排班返回 4001，不生成有效卡或旷工记录。
- [FR-CHK-3] GPS 打卡使用 Haversine 公式计算球面距离，超出配置半径拒绝并提示；半径取自员工所属考勤组的 `geofenceRadiusMeters`，不写死在代码里。
- [FR-CHK-4] 核身前核验本人对当前档案照片的单独授权。无照片、未授权、授权已撤回时，不读取底图或调用 SDK，提示使用 GPS 或 WiFi。通过活体检测且 1:1 相似度不低于考勤组阈值才通过。仅保存分数、结果、时间戳，核身采集数据用后即弃。
- [FR-CHK-5] SDK 故障或超时自动改用 GPS 或可信 WiFi，写审计日志。替代校验通过才记 DEGRADED。活体明确拒绝或相似度低于阈值时本次人脸校验失败。
- [FR-CHK-6] 同一员工、班次日期、方向和方式在考勤组窗口内（默认 5 分钟）重复提交，返回首次成功结果。上班、下班独立处理。失败的尝试不占用有效卡名额。同一班次同方向已有有效卡时，改用其他方式重打必须拒绝，提示已打上班卡或下班卡，并显示原时间。不得新增有效记录、覆盖首次记录或重复触发统计。
- [FR-CHK-7] 打卡成功后发布 `打卡已提交` 领域事件，供判定上下文异步消费。
- [FR-CHK-8] 打卡上下文通过 ACL 读取考勤组参数；HR 动态调整参数后，缓存按参数键精准失效，下一次打卡即使用新值。
- [FR-CHK-9] 服务端依据可信网络信息核对公司 WiFi 白名单。可验证但不在白名单时拒绝 WiFi 打卡。无法获取可信凭据时提示改用 GPS 并校验围栏，定位被拒或超出围栏时不写成功记录。
- [FR-CHK-10] 早于应退时间时提示提前时长、早退阈值和预计结果，提供「确认下班」「取消」。取消不写记录，确认后仍执行常规校验并按实退时间记录。只有提前时长超过阈值才判早退。

## 5. 验收标准

- 正常：公司范围内 GPS/WiFi 打卡成功；人脸打卡返回相似度分数与通过状态。
- 异常：围栏外 GPS、核身低分均不通过。09:00 GPS 上班成功后，09:03 GPS 重试返回原记录，换 WiFi 重打上班卡则拒绝并提示「已打上班卡，原打卡时间 09:00」。同一时刻的下班请求单独校验。
- 边界：18:00 下班、阈值 10 分钟，17:50 提示提前 10 分钟但不判早退，17:45 提示提前 15 分钟且将判早退。取消后不写卡，确认后可成功签退。上班后 4 分钟内提交下班卡，方向和结果独立。跨天归起始日，时间戳存 UTC。
- 权限与降级：撤回授权后核身调用数为零。可信白名单通过，手填同名 WiFi 不能放行，缺少可信信息且 GPS 在围栏外时拒绝。
- 真实 SDK：使用已授权的当前照片和单人采集图，单帧防伪通过后按原库公式 `max(0, 1 - distance / 4)` 计算相似度。默认阈值下 0.85 通过，低于 0.85 拒绝。无脸、多人、回传底图、防伪拒绝均不能按故障放行。单帧防伪不能证明实时采集。
- 故障：模型缺失、原生依赖加载失败、推理繁忙或超时须记录审计，替代校验失败时不产生有效卡。容器内真实比对须与模拟测试分别记录。

## 6. 本上下文非功能需求

- 性能：打卡接口 P95 < 500ms（不含第三方 AI 超时）；围栏计算本地完成。
- 安全：人脸特征不落业务库；视频流处理完即丢弃；位置信息仅用于当场校验，不做轨迹留存。
- 一致性：记录写入与幂等键设置需在同一 MySQL 事务内，避免重复记录；考勤组参数变更按配置键精准失效缓存。
- 可观测：每次打卡记录校验链路日志（英文），含 traceId、方式、结果。

## 7. 与其他上下文的接口 / 依赖

- 上游：排班（应打卡时间）、组织员工（员工状态）。
- 下游：考勤判定与处置（消费 `打卡已提交` 事件）。
- ACL：后端核验员工身份、档案照片版本和授权后，向进程内 C# 类库传入受控底图与当次采集图。类库使用 FaceRecognitionDotNet 和 ONNX 单帧防伪，返回防伪结果及可用的相似度，由考勤系统按组阈值判定。浏览器不能指定底图或提交核身结论。
- OHS：`TodayShift { employeeId, workDate, startTime, endTime, lateGraceMin, earlyLeaveThresholdMin, inTime, outTime, inStatus, outStatus }`。

## 8. 确认记录

- [x] 人脸相似度阈值已改为考勤组可配置参数，初始值已确认 0.85。
- [x] 同一班次日期允许上下班各一次有效打卡，见 G1 第二轮和 TC-CHK-04。
- [x] 上下班分开展示参数和提示，提前下班可确认提交。
- [x] 同方向换方式重复打卡被拒绝并显示原时间，见 FR-CHK-6。
- [x] 公司 WiFi 白名单校验，无法验证时改用 GPS 围栏。
- [x] v1.2 恢复原 C# 识别逻辑，改为进程内类库，并在本地 Docker 中验证真实 SDK，已通过 G1 确认。
