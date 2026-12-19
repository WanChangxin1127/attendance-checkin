# 打卡上下文 · 功能实现设计  v1.2  2026-12-19

- **类型**：Core；**错误码号段**：4000–4999

## 1. 代码入口

`src/Api/Routes.cs` 映射 HTTP 接口，主要实现为 Punches、Verification、Schedule 和 AttendanceEvents。

## 2. 业务规则与数据

显示当日上下班阈值和已打卡时间。提交前锁定员工，读取有效班次、考勤组和同方向历史卡。换方式拒绝重打，提前下班必须显式确认。

GPS 使用 Haversine 距离与组半径。WiFi 凭据由受信 HTTPS 服务校验并核对白名单。人脸比对走本地 C# 类库，见 [ADR-005](adr/005-face-verification-degradation.md)。成功后写 chk_attendance_record，提交后重算。

## 3. 回归验证

test/n6/punch.cjs、browser.cjs、performance.cjs 及 test/face/container.mjs 分别验证业务、浏览器、并发和容器内真实模型。
