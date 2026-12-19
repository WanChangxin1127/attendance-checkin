# 第 01 周 · 员工考勤打卡系统

> 本项目仅限非商业用途，商业使用需另行取得授权。详见 [LICENSE](LICENSE)。
>
> 一周一系统 · Q1 基础业务系统 · 入门难度
> [v1.1 需求](dev/docs/prd/00-prd-overview.md#6-补充确认清单)已通过 G1 补充确认。计划和编码进度见[执行卡](dev/docs/执行卡.md)。

## 项目定位

从零搭建一个可演示的员工考勤打卡系统，覆盖班次模板、排班、定位/人脸打卡、迟到早退异常判定、补卡审批与月度报表。全年统一技术栈：Vue3 + Vite + Element Plus + Spring Boot 3 + MySQL 8 + Redis，AI 能力以可插拔方式接入。

## 本地运行

使用 JDK 21、Maven 3.9、Node.js 22.12+、MySQL 8 和 Redis。先建好隔离的 `attendance` 库及有权初始化该库的开发账号。下列命令在项目根目录的 PowerShell 中执行。

```powershell
$env:DB_USER = 'attendance'
$env:DB_PASSWORD = Read-Host 'MySQL 密码' -MaskInput
$env:DEMO_PASSWORD = Read-Host '首次初始化的演示密码，至少 10 位' -MaskInput
$env:DB_INIT = 'always'
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:FACE_MODE = 'mock'
$env:OPENAPI_ENABLED = 'true'
mvn -f dev/pom.xml clean package
java "-Duser.timezone=UTC" -jar dev/target/attendance-1.0.0.jar
```

另开终端执行 `npm.cmd --prefix dev/frontend ci` 和 `npm.cmd --prefix dev/frontend run dev`，访问 [个人打卡页](http://127.0.0.1:5173)。员工账号为 `employee`、`employee2`、`employee3`，主管为 `manager`，HR 为 `hr`，系统管理员为 `admin`。所有角色先进入个人打卡页。

首次初始化从环境变量设置演示密码，重复启动不覆盖已有密码。已有数据环境用 `DB_INIT=never`，请勿将演示配置用于生产。默认后端端口为 8080，可通过 `PORT` 和前端的 `API_TARGET` 成对调整。自测和外部服务说明见 [N5 开发记录](dev/docs/05_编码与自测.md)。脚本化部署（`build` / `start` / `stop` / `verify`）见 [dev/deployments/README.md](dev/deployments/README.md)。

## 本地人脸核身

按 [EasyAi-Face 部署说明](dev/docs/tech/face-service.md) 启用真实 SDK 和单帧防伪模型。默认示例使用模拟模式。合成样本测试只验证演示流程，不能证明真人活体或生产防作弊效果。

## 文档入口

- 开发说明：[dev/README.MD](dev/README.MD)（系统名称、部署方式、技术栈、功能说明）· [English](dev/README_EN.MD)
- 产品文档：`dev/docs/`
- N1 详细需求入口：`dev/docs/01_详细需求.md`
- PRD 总览：`dev/docs/prd/00-prd-overview.md`
- 统一语言词典：`dev/docs/glossary.md`
- 原始周计划：`../plans/第01周开发计划.md`

## 许可

源码公开，采用 [PolyForm Noncommercial License 1.0.0](LICENSE)。`Required Notice: Copyright WanChangxin`。

## 内容素材

`content/` 用于存放文章、脚本、图片与视频素材，按项目约定不入库。
