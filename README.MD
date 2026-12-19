# 开发说明 · 员工考勤打卡系统

> 本项目仅限非商业用途，商业使用需另行取得授权。详见 [LICENSE](LICENSE)。
>
> 本文件面向开发者，说明系统名称、功能范围、技术栈与部署方式。

## 系统名称

员工考勤打卡系统（Attendance Check-in System）：面向企业员工、部门主管与 HR 的考勤管理演示系统，跑通「配置班次 → 排班 → 打卡 → 异常判定 → 补卡审批 → 月度报表」主链路。

## 功能说明

| 模块 | 说明 |
| --- | --- |
| 身份与权限 | 员工、部门主管、HR 考勤管理员、系统管理员四类角色，按角色控制菜单与数据范围 |
| 组织员工 | 部门、员工档案、考勤组归属与档案照片授权 |
| 排班管理 | 班次模板（含跨日夜班）、排班、指定调班与调班申请审批 |
| 员工端打卡 | 定位围栏、Wi-Fi、人脸核身三种验证方式；支持上班卡与下班卡、幂等与重复打卡提示 |
| 异常判定与补卡 | 迟到、早退、缺卡、旷工判定；站内提醒；补卡申请与主管/HR 审批；审批后自动重算当日统计 |
| 月度报表 | 按部门生成月度考勤报表，支持 Excel 流式导出 |
| AI 能力 | 人脸核身（EasyAi-Face，可降级）与智能提醒，均为可插拔接入 |

演示账号：员工 `employee` / `employee2` / `employee3`，主管 `manager`，HR `hr`，系统管理员 `admin`。首次初始化时通过 `DEMO_PASSWORD` 环境变量设置统一演示密码。

## 技术栈

| 层次 | 选型 |
| --- | --- |
| 前端 | Vue 3 + TypeScript + Vite + Element Plus |
| 后端 | Spring Boot 3 + MyBatis-Plus（单 Maven 模块） |
| 数据库 | MySQL 8（18 张表，建表与种子数据见 `src/main/resources/db/`） |
| 缓存 | Redis（排班缓存、幂等、配置缓存） |
| 定时任务 | Spring `@Scheduled` |
| 报表导出 | EasyExcel |
| AI 核身 | EasyAi-Face（独立 Java 服务，`FACE_MODE=disabled / mock / sdk` 三档切换） |
| 运行环境 | JDK 21、Maven 3.9、Node.js 22.12+、MySQL 8、Redis |

## 部署方式

### 脚本部署（推荐）

前置条件：JDK 21、Maven 3.9、Node.js 22，以及可用的 Docker（Docker Desktop / Rancher Desktop，含 Docker Compose v2）。MySQL 8、Redis 7、RabbitMQ 3 由 [docker-compose.yml](deployments/docker-compose.yml) 启动，默认映射到宿主机 `127.0.0.1` 的 `13306` / `16379` / `5673`、`15673`，不与系统自带服务冲突；首次启动自动执行建表与种子脚本。

在仓库根目录执行（本地即 `dev/` 目录）：

```powershell
Copy-Item deployments/.env.example deployments/.env
# 编辑 deployments/.env，填写 MYSQL_ROOT_PASSWORD / DB_PASSWORD / REDIS_PASSWORD / RABBITMQ_DEFAULT_PASS 等，不要提交 .env

powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 build
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 start
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 verify
powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 stop
```

脚本支持 `build` / `start` / `stop` / `restart` / `status` / `verify` / `infra-up` / `infra-down`。`start` 用 Docker Compose 启动 MySQL → Redis → RabbitMQ 并等待健康检查，再启动人脸服务（可选）→ 后端 → 前端；`stop` 逆序停止应用并 `compose down` 中间件（保留数据卷）。默认访问地址：后端 `http://127.0.0.1:8080`，前端 `http://127.0.0.1:5173`，RabbitMQ 管理台 `http://127.0.0.1:15673`。详细参数与排错见 [部署脚本说明](deployments/README.md)。

### 手工启动

不使用脚本时，先用 `docker compose -f deployments/docker-compose.yml --env-file deployments/.env up -d --wait` 启动中间件，再执行：

```powershell
mvn -f pom.xml clean package -DskipTests
java -Duser.timezone=UTC -jar target/attendance-1.0.0.jar

npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run dev
```

人脸核身默认关闭；启用真实 SDK 与单帧防伪模型见 [EasyAi-Face 部署说明](docs/tech/face-service.md)。

## 目录说明

```
仓库根/
├── README.MD          # 本文件
├── README_EN.MD       # 英文版开发说明
├── LICENSE            # 许可协议：PolyForm NC 1.0.0
├── .gitignore         # 忽略规则
├── docs/              # 产品与流程文档（PRD、计划、报告及 prd/、domain/、tech/、tasks/ 等子目录）
├── src/               # 后端源码（含人脸核身服务 src/face）
├── test/              # 测试脚本、用例与 Postman 集合
├── frontend/          # 前端源码
├── deployments/       # 部署脚本、Compose 与环境变量模板（.env、.run/ 不入库）
└── pom.xml            # 后端 Maven 构建入口
```

## 文档入口

- [详细需求（N1）](docs/01_详细需求.md)
- [开发计划（N2）](docs/02_开发计划.md)
- [测试计划（N3）](docs/03_测试计划.md)
- [部署计划（N4）](docs/04_部署计划.md)
- [文档索引](docs/README.md)
