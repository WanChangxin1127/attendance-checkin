# 部署脚本 · 员工考勤打卡系统

本目录存放本项目的部署配置与脚本，对应 [N4 部署计划](../docs/04_部署计划.md) 和 [N7 部署验证](../docs/07_部署验证.md)。

## 目录内容

| 文件 | 用途 |
| --- | --- |
| `deploy.ps1` | 部署入口脚本：`build` / `start` / `stop` / `restart` / `status` / `verify` |
| `.env.example` | 环境变量模板（可入库，不含真实密钥） |
| `.env` | 本机实际配置（由 `.env.example` 复制，**不入库**） |
| `.run/` | 运行时 PID 与日志（自动生成，**不入库**） |

## 前置条件

- Windows PowerShell 5.1 或 PowerShell 7，执行策略允许运行本地脚本（示例命令带 `-ExecutionPolicy Bypass`）。
- JDK 21、Maven 3.9、Node.js 22、npm、MySQL 客户端、Redis 客户端。
- MySQL 8 与 Redis 已启动，且已按 [部署计划 §3.2–3.3](../docs/04_部署计划.md) 建库并初始化表结构。
- 脚本按 `MySQL → Redis → 人脸服务（可选）→ 后端 → 前端` 顺序启动，`stop` 按相反顺序停止。本脚本**不负责**启动 MySQL 和 Redis 本身。

## 快速使用

在项目根目录执行：

```powershell
Copy-Item dev/deployments/.env.example dev/deployments/.env
# 编辑 dev/deployments/.env，填写数据库账号、密码、演示口令等；不要把 .env 提交到 git

powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 build
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 start
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 verify
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 status
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 stop
```

`restart` 等价于 `stop` 后 `start`。

## 配置说明

- 脚本启动时读取 `dev/deployments/.env`；**已存在的进程环境变量优先于文件中的值**，因此密钥可以直接从 shell 注入，不必落盘。
- `PORT`：后端端口（默认 `8080`）；`FRONTEND_PORT`：前端端口（默认 `5173`）；前端代理会自动指向 `http://127.0.0.1:<PORT>`。
- `DB_HOST/DB_PORT/DB_USER/DB_PASSWORD` 与 `REDIS_HOST/REDIS_PORT/REDIS_PASSWORD` 决定连接目标；`DB_PASSWORD` 为启动后端必填。
- `FRONTEND_MODE=preview` 使用构建后的 `dev/frontend/dist` 启动 Vite preview（默认）；`FRONTEND_MODE=dev` 启动开发服务器。
- `BUILD_OUTPUT`：可选，把 Maven 构建输出重定向到同步盘之外，避免同步盘占用 jar 导致打包失败；默认 `dev/target`。
- `DB_INIT=never` 为日常启动默认值；首次空库初始化时才设为 `always` 并设置 `DEMO_PASSWORD`（至少 10 位）。

## 人脸核身（FACE_MODE=sdk）

默认 `FACE_MODE=disabled`。设为 `sdk` 后先执行 `build`，再执行 `start`。脚本用 JDK 21 构建并启动本机 EasyAi-Face 核身服务。

- 必填：`FACE_SECRET`（至少 32 位）、`PHOTO_STORE`、`FACE_MODELS`、`FACE_PFX`、`FACE_PFX_PASSWORD`。使用自签证书时，设置 `FACE_CA` 指向受信任的 PEM 证书供健康检查使用。
- `FACE_URL` 默认 `https://127.0.0.1:<FACE_PORT>/face`。
- 后端访问 HTTPS 核身服务需要在本次 Java 进程中配置信任库（`JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=...`）；证书、模型和底图的准备步骤见 [本地核身说明](../docs/tech/face-service.md)。
- 合成样本仅用于演示流程验证；日志不输出照片或特征。

## 输出物与排错

- 日志：`dev/deployments/.run/backend.out.log`、`backend.err.log`、`frontend.out.log`、`frontend.err.log`、`face.out.log`、`face.err.log`。
- `verify` 检查：后端健康 `UP`、前端页面 HTTP 200、MySQL 端口可达、Redis `PING`（存在 `redis-cli` 时）、`FACE_MODE=sdk` 时人脸服务健康检查。
- 常见故障、回滚与缓存处理见 [部署计划 §6–§7](../docs/04_部署计划.md)。
- 本脚本仅用于本机演示环境，不构成生产发布流水线；演示环境不配置短信或企业微信发送端。
