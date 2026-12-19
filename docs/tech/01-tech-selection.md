# 技术选型与架构 · v1.2

## 1. 应用边界

Vue 3、TypeScript、Vite 和 Element Plus 构建静态页面。ASP.NET Core 10 以一个进程提供页面、38 个业务操作和健康检查。Minimal API 的路由组与过滤器负责映射请求、解析登录身份和提交事务。MySQL 8 持久化数据，Redis 7 缓存班次和考勤组，RabbitMQ 3 仅保留为本地配套组件。

## 2. 解决方案

| 位置 | 职责 |
| --- | --- |
| src/Api/Program.cs、HostSetup.cs、Routes.cs | 入口、依赖注入、请求过滤、错误本地化和 OpenAPI |
| src/Api/Store.cs、Row.cs、Cache.cs | Dapper、MySqlConnector、数据库事务、SQL 投影与 Redis 缓存 |
| src/Api/AttendanceEvents.cs、Scheduler.cs | 提交后重算和定时补偿 |
| src/Api/Verification.cs、src/face | 授权后调用 FaceRecognitionDotNet 与 ONNX，外部提醒和 WiFi 校验 |
| src/db | 新卷建表与演示种子，按 utf8mb4 导入 |
| test/Acceptance、test/face | 隔离时钟和测试替身、合成样本验证程序，均不打入应用镜像 |

## 3. 数据与故障处理

写操作使用请求级连接和事务。打卡与调班先落库，再独立重算。补卡审批、异常更新和统计重算共用事务。以班次日期归属跨夜记录，时间戳按 UTC 存储，业务日历按北京时间解释。Redis 故障直接回源。数据库行锁和有效方向唯一键保障并发幂等。核身服务不可用时校验替代凭据，拒绝结果不自动放行。

## 4. 构建与交付

[部署说明](../../deployments/README.md)包含本地开发、Release 发布、Compose 启停和排错。Docker 多阶段构建分别生成网页与 linux-x64 发布目录，最终镜像以非 root 用户运行。模型与档案通过外部只读目录提供。

## 5. 阶段出口标准

六份实现设计分别对应[身份](identity-access-impl-design.md)、[组织](organization-impl-design.md)、[排班](scheduling-impl-design.md)、[打卡](checkin-impl-design.md)、[处置](attendance-disposition-impl-design.md)、[报表](reporting-impl-design.md)。执行结果见[回归报告](../06_测试报告.md)和[部署验证](../07_部署验证.md)。
