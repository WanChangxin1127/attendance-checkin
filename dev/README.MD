# 开发说明 · 员工考勤打卡系统

> 本项目仅限非商业用途，商业使用需另行取得授权。详见 [LICENSE](LICENSE)。
>
> 一周一系统 · 第 01 周 · 员工考勤打卡系统（`week-01-attendance-checkin`）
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
| 数据库 | MySQL 8（18 张表，建表与种子数据见 `dev/src/main/resources/db/`） |
| 缓存 | Redis（排班缓存、幂等、配置缓存） |
| 定时任务 | Spring `@Scheduled` |
| 报表导出 | EasyExcel |
| AI 核身 | EasyAi-Face（独立 Java 服务，`FACE_MODE=disabled / mock / sdk` 三档切换） |
| 运行环境 | JDK 21、Maven 3.9、Node.js 22.12+、MySQL 8、Redis |

## 部署方式

### 脚本部署（推荐）

前置条件：JDK 21、Maven 3.9、Node.js 22、MySQL 8 与 Redis 已启动，并已按 [部署计划](docs/04_部署计划.md) 建好隔离的 `attendance` 库与初始化账号。

在项目根目录执行：

```powershell
Copy-Item dev/deployments/.env.example dev/deployments/.env
# 编辑 dev/deployments/.env，填写 DB_USER / DB_PASSWORD / DEMO_PASSWORD 等，不要提交 .env

powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 build
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 start
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 verify
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 stop
```

脚本支持 `build` / `start` / `stop` / `restart` / `status` / `verify`，按 `MySQL → Redis → 人脸服务（可选）→ 后端 → 前端` 顺序启动。默认访问地址：后端 `http://127.0.0.1:8080`，前端 `http://127.0.0.1:5173`。详细参数与排错见 [部署脚本说明](deployments/README.md)。

### 手工启动

```powershell
$env:DB_USER = 'attendance'
$env:DB_PASSWORD = Read-Host 'MySQL 密码' -MaskInput
$env:DEMO_PASSWORD = Read-Host '首次初始化的演示密码，至少 10 位' -MaskInput
$env:DB_INIT = 'always'
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:FACE_MODE = 'mock'
mvn -f dev/pom.xml clean package
java "-Duser.timezone=UTC" -jar dev/target/attendance-1.0.0.jar

npm.cmd --prefix dev/frontend ci
npm.cmd --prefix dev/frontend run dev
```

人脸核身默认关闭；启用真实 SDK 与单帧防伪模型见 [EasyAi-Face 部署说明](docs/tech/face-service.md)。

## 目录说明

```
dev/
├── README.MD          # 本文件
├── README_EN.MD       # 英文版开发说明
├── LICENSE            # 许可协议：PolyForm NC 1.0.0
├── .gitignore         # 忽略规则
├── docs/              # 产品与流程文档（PRD、计划、报告）
├── src/               # 后端源码（含人脸核身服务 src/face）
├── test/              # 测试脚本与 Postman 集合
├── frontend/          # 前端源码
├── deployments/       # 部署脚本与环境变量模板
└── pom.xml            # 后端 Maven 构建入口
```

## 文档入口

- [详细需求（N1）](docs/01_详细需求.md)
- [开发计划（N2）](docs/02_开发计划.md)
- [测试计划（N3）](docs/03_测试计划.md)
- [部署计划（N4）](docs/04_部署计划.md)
- [文档索引](docs/README.md)
