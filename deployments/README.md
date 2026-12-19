# 部署脚本 · 员工考勤打卡系统

本目录存放本项目的部署配置与脚本，对应 [N4 部署计划](../docs/04_部署计划.md) 和 [N7 部署验证](../docs/07_部署验证.md)。
MySQL 8、Redis 7、RabbitMQ 3 统一由 [docker-compose.yml](docker-compose.yml) 启动，`deploy.ps1` 负责编排中间件与后端、前端、人脸服务。

## 目录内容

| 文件 | 用途 |
| --- | --- |
| `deploy.ps1` | 部署入口脚本：`build` / `start` / `stop` / `restart` / `status` / `verify` / `infra-up` / `infra-down` |
| `docker-compose.yml` | 中间件栈：MySQL 8、Redis 7、RabbitMQ 3（management），含健康检查与命名卷 |
| `.env.example` | 环境变量模板（可入库，不含真实密钥）；Compose 与脚本共用 |
| `.env` | 本机实际配置（由 `.env.example` 复制，**不入库**） |
| `.run/` | 运行时 PID 与日志（自动生成，**不入库**） |

## 中间件容器

| 服务 | 镜像 | 主机端口（默认，仅绑定 127.0.0.1） | 说明 |
| --- | --- | --- | --- |
| `mysql` | `mysql:8.0` | `13306 -> 3306` | 库名固定 `attendance`；首次空卷自动执行 `schema.sql`、`data.sql` |
| `redis` | `redis:7-alpine` | `16379 -> 6379` | 开启 AOF，`REDIS_PASSWORD` 鉴权 |
| `rabbitmq` | `rabbitmq:3-management-alpine` | `5673 -> 5672`（AMQP）、`15673 -> 15672`（管理台） | 管理台 `http://127.0.0.1:15673`，账号见 `.env` |

- 默认端口避开系统自带的 3306 / 6379 / 5672 / 15672，不会干扰本机已安装的 MySQL、Redis、RabbitMQ 服务；需要时可在 `.env` 改 `DB_PORT`、`REDIS_PORT`、`RABBITMQ_PORT`、`RABBITMQ_MANAGEMENT_PORT`。
- 数据保存在 Docker 命名卷（`attendance_mysql_data`、`attendance_redis_data`、`attendance_rabbitmq_data`）。`stop` / `infra-down` 只执行 `docker compose down`，**不会删除卷**；要清空并重新初始化演示库，需手工执行 `docker compose down -v` 后重新 `start`。
- 本项目当前业务只使用 MySQL 与 Redis；RabbitMQ 作为统一中间件栈一并启动，供后续能力使用，应用本身暂不消费消息队列。

## 前置条件

- Windows PowerShell 5.1 或 PowerShell 7，执行策略允许运行本地脚本（示例命令带 `-ExecutionPolicy Bypass`）。
- Docker Desktop 或 Rancher Desktop，且 `docker compose version` 可用（Compose v2+）。
- 需要 JDK 21、Maven 3.9、Node.js 22 与 npm 用于 `build`，`start` 需要 JDK 21 与 Node.js 22。
- 首次执行 `start` 会自动拉取 MySQL / Redis / RabbitMQ 镜像并等待健康检查通过。

## 快速使用

在仓库根目录（`dev/`）或任意目录执行：

```powershell
Copy-Item deployments/.env.example deployments/.env
# 编辑 deployments/.env，修改 MYSQL_ROOT_PASSWORD、DB_PASSWORD、REDIS_PASSWORD、RABBITMQ_DEFAULT_PASS 等；不要把 .env 提交到 git

powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 build
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 start
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 verify
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 status
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 stop
```

单独管理中间件：

```powershell
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 infra-up
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 infra-down
# 或直接使用 Compose
docker compose -f deployments/docker-compose.yml --env-file deployments/.env up -d --wait
docker compose -f deployments/docker-compose.yml --env-file deployments/.env down
```

`start` 顺序：Docker Compose 中间件（MySQL → Redis → RabbitMQ，等待健康）→ 人脸服务（可选）→ 后端 → 前端；`stop` 按相反顺序停止应用并 `compose down` 中间件（保留数据卷）。`restart` 等价于 `stop` 后 `start`。

## 配置说明

- 脚本与 Compose 共用 `deployments/.env`；**已存在的进程环境变量优先于文件中的值**，因此密钥可以直接从 shell 注入，不必落盘。
- `DB_HOST/DB_PORT`、`REDIS_HOST/REDIS_PORT`、`RABBITMQ_PORT/RABBITMQ_MANAGEMENT_PORT` 同时决定 Compose 的主机端口映射和后端连接目标。
- `DB_USER/DB_PASSWORD` 为 MySQL 首个业务账号；`MYSQL_ROOT_PASSWORD` 为 root 口令；`REDIS_PASSWORD` 为 Redis 口令；`RABBITMQ_DEFAULT_USER/RABBITMQ_DEFAULT_PASS` 为 RabbitMQ 账号。上述均须填写，否则 `start` 会明确报错。
- `DB_INIT=never` 为默认值：Compose 首次建库时已执行 `schema.sql` 与 `data.sql`。仅当不使用 Compose 初始化、需要应用自行建表时才设为 `always` 并配置不少于 10 位的 `DEMO_PASSWORD`。
- `PORT`：后端端口（默认 `8080`）；`FRONTEND_PORT`：前端端口（默认 `5173`）；前端代理自动指向 `http://127.0.0.1:<PORT>`。
- `FRONTEND_MODE=preview` 使用构建后的 `frontend/dist` 启动 Vite preview（默认）；`FRONTEND_MODE=dev` 启动开发服务器。
- `BUILD_OUTPUT`：可选，把 Maven 构建输出重定向到同步盘之外，避免同步盘占用 jar 导致打包失败；默认 `target/`。
- `.env` 中的值请避免首尾空格、`#` 与 `$`，以免 Compose 插值出现歧义。

## 人脸核身（FACE_MODE=sdk）

默认 `FACE_MODE=disabled`。设为 `sdk` 后先执行 `build`，再执行 `start`。脚本用 JDK 21 构建并启动本机 EasyAi-Face 核身服务。

- 必填：`FACE_SECRET`（至少 32 位）、`PHOTO_STORE`、`FACE_MODELS`、`FACE_PFX`、`FACE_PFX_PASSWORD`。使用自签证书时，设置 `FACE_CA` 指向受信任的 PEM 证书供健康检查使用。
- `FACE_URL` 默认 `https://127.0.0.1:<FACE_PORT>/face`。
- 后端访问 HTTPS 核身服务需要在本次 Java 进程中配置信任库（`JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=...`）；证书、模型和底图的准备步骤见 [本地核身说明](../docs/tech/face-service.md)。
- 合成样本仅用于演示流程验证；日志不输出照片或特征。

## 输出物与排错

- 应用日志：`deployments/.run/backend.out.log`、`backend.err.log`、`frontend.out.log`、`frontend.err.log`、`face.out.log`、`face.err.log`。
- 中间件日志：`docker compose -f deployments/docker-compose.yml --env-file deployments/.env logs -f mysql redis rabbitmq`。
- `verify` 检查：后端健康 `UP`、前端页面 HTTP 200、MySQL 容器运行且端口可达、Redis `PING` 返回 `PONG`、RabbitMQ 端口可达且 `rabbitmq-diagnostics ping` 通过、`FACE_MODE=sdk` 时人脸服务健康。
- `status` 同时显示应用进程状态、健康地址与 Compose 服务表。
- 端口被占用：改 `.env` 中对应端口后重新 `start`；首次初始化脚本只在空数据卷执行，改配置后如需重新初始化请先 `docker compose down -v`（会清空演示数据）。
- 常见故障、回滚与缓存处理见 [部署计划 §6–§7](../docs/04_部署计划.md)。
- 本脚本仅用于本机演示环境，不构成生产发布流水线；演示环境不配置短信或企业微信发送端。
