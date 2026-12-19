# 打卡上下文 · 功能实现设计  v1.1  2026-12-19

- **类型**：Core；**错误码号段**：4000–4999

## 1. 包路径

```
domain/checkin/             AttendanceRecord、Geofence、CheckType、FaceScore、CheckinErrorCodes
application/checkin/        CheckInUseCase、TodayShiftQuery、GeofenceValidator、IdempotencyGuard
api/checkin/                AttendanceController、CheckInRequest/Response
infrastructure/persistence/ ChkAttendanceRecordMapper、ChkGeofenceConfigMapper
infrastructure/cache/       IdempotencyStore（Redis SETNX）、ConfigCache（考勤组参数）
infrastructure/acl/         FaceVerificationClient、AttendanceGroupConfigAcl
```

## 2. 关键类职责

- `AttendanceRecord`（聚合根）：记录打卡事实；`status = VALID / REJECTED / DEGRADED`。
- `Geofence`（值对象）：封装 Haversine 距离计算与半径判定，半径来自考勤组配置。
- `CheckInUseCase`：核对身份与排班，按方向查原卡。若无原卡，检查提前下班确认，再验证方式，成功提交后发布一次事件。提前下班返回提前分钟和是否早退，确认后按服务端时间重算。
- `IdempotencyGuard` 按员工、班次日期、方向去重。窗口内同方式返回原结果，跨方式返回 409 / 4005、direction 和 originalCheckTime。见 [ADR-004](adr/004-redis-idempotency.md)。
- `FaceVerificationClient` 先核对当前照片授权，仅 SDK 故障或超时进入替代验证。低分、活体不通过均拒绝本次核身。
- `WifiVerifier` 仅接受可信来源的网络凭据。白名单不匹配拒绝，无法核验则改用 GPS 并要求围栏通过。手填 SSID 不可信。

## 3. 持久化与仓储

- 表 `chk_attendance_record` 按 `employee_id, work_date, valid_direction` 唯一。记录 `direction, check_time, requested_type, check_type, status, idempotency_key`，拒绝时有效方向为空。定位仅作当场校验。
- 表 `chk_geofence_config`：`office_name, lat, lng, radius_meters`；本期半径以考勤组为准，表保留办公点坐标。
- 仓储只持久化聚合根；领域层不引入 MyBatis 注解。

## 4. 跨边界

- 上游：排班（应打卡时间）、组织员工（员工状态）、考勤组配置（参数，经 ACL）。
- 下游：判定上下文消费 `打卡已提交` 事件。
- 对外 OHS：`TodayShift { employeeId, workDate, startTime, endTime, lateGraceMin, earlyLeaveThresholdMin, inTime, outTime, inStatus, outStatus }`。

## 5. 技术组件与测试

- 高德 JS API 仅用于前端展示；距离校验在后端完成。
- 测试：围栏内/外、人脸通过与降级、幂等命中、跨天日期归属、UTC 与展示时区转换。
