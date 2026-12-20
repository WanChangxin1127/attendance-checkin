# 开发说明 · 员工考勤打卡系统

> 本项目仅限非商业用途，商业使用需另行取得授权。详见 [LICENSE](LICENSE)。
>
> 本文件面向开发者，说明系统名称、功能范围、技术栈与部署方式。

> 从旧版升级前先执行[数据库与照片存储迁移](docs/04_部署计划.md#从-v12-升级)。HR 在「组织员工」录入照片，员工在「个人设置」授权。现场照片需保留 GPS，缺少位置时请重拍或另选方式。只保留匹配的办公点和来源。

## 系统名称

员工考勤打卡系统（Attendance Check-in System）：面向企业员工、部门主管与 HR 的考勤管理演示系统，跑通「配置班次 → 排班 → 打卡 → 异常判定 → 补卡审批 → 月度报表」主链路。

## 功能说明

| 模块 | 说明 |
| --- | --- |
| 身份与权限 | 员工、部门主管、HR 考勤管理员、系统管理员四类角色，按角色控制菜单与数据范围 |
| 组织员工 | 部门、员工档案、考勤组、照片上传及预览、换照、删除与本人单独授权 |
| 排班管理 | 班次模板（含跨日夜班）、排班、指定调班与调班申请审批 |
| 公司 WiFi | HR、系统管理员在「考勤设置 → 公司 WiFi」维护全公司名单，保存即生效。打卡需[可信核验服务与企业终端凭据](deployments/README.md#公司-wifi) |
| 员工端打卡 | 设备定位、Wi-Fi 或现场照片 GPS 围栏与人脸双重核验；支持上班卡与下班卡、幂等与重复打卡提示 |
| 异常判定与补卡 | 迟到、早退、缺卡、旷工判定；站内提醒；补卡申请与主管/HR 审批；审批后自动重算当日统计 |
| 月度报表 | 按部门生成月度考勤报表，支持 Excel 流式导出 |
| AI 能力 | 人脸核身（FaceRecognitionDotNet + ONNX 单帧防伪，可降级）与智能提醒，均为可插拔接入 |

演示账号：员工 `employee` / `employee2` / `employee3`，主管 `manager`，HR `hr`，系统管理员 `admin`。首次初始化时通过 `DEMO_PASSWORD` 环境变量设置统一演示密码。

所有角色均可在「个人设置 → 修改密码」验证当前密码并设置新密码（至少 10 个字符，UTF-8 最多 72 字节）。保存后原会话失效，请用新密码重新登录。修改环境变量不会重置已有密码。

## 本地 Docker 部署

使用支持 Linux x64 容器的 Docker、支持 `--wait` 的 Docker Compose 和 PowerShell。在仓库根目录准备配置。

```powershell
if (!(Test-Path deployments/.env)) { Copy-Item deployments/.env.example deployments/.env }
```

编辑 `deployments/.env`，分别设置 `MYSQL_ROOT_PASSWORD`、`DB_PASSWORD`、`REDIS_PASSWORD`、`RABBITMQ_DEFAULT_PASS` 和至少 10 位的 `DEMO_PASSWORD`。保留已有卷时沿用原数据库密码。

```powershell
powershell -File deployments/deploy.ps1 start
```

脚本构建前后端，启动应用、MySQL、Redis 和 RabbitMQ 并自动验证。失败返回非零退出码。首次启动初始化演示数据，后续启动复用同一 Compose 项目的命名卷。打开 [考勤系统](http://127.0.0.1:8080) 或 [健康检查](http://127.0.0.1:8080/actuator/health)。页面和 `/api` 共用端口。

查看状态用 `powershell -File deployments/deploy.ps1 status`，复查用 `powershell -File deployments/deploy.ps1 verify`。停止并保留数据库、照片等数据卷用 `powershell -File deployments/deploy.ps1 stop`。

人脸识别默认关闭。真实模式需额外挂载只读模型和授权底图，按 [核身配置](docs/tech/face-service.md) 操作。浏览器无需连接独立核身端口。验证、停止、升级及常见问题见[部署说明](deployments/README.md)。

## 开发与打包

Vue 3 · TypeScript · Vite · Element Plus · C# · ASP.NET Core 10 Minimal API · Dapper · MySqlConnector · MySQL 8 · Redis 7 · MiniExcel。BackgroundService 定期补判异常。开发环境使用 .NET 10 SDK 和 Node.js 22.12+。Windows x64 打包命令如下。

```powershell
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
dotnet build Attendance.slnx -c Release
dotnet publish src/Api -c Release -r win-x64 --no-self-contained -o artifacts/publish
```

发布目录含前端资源、后端和核身类库，运行需要 ASP.NET Core 10 运行时。请按[配置说明](deployments/README.md)注入环境变量，再运行 `dotnet artifacts/publish/Attendance.Api.dll`。

## 源码与验证

- `src/Api/` 业务接口与后台任务，`src/face/` C# 核身类库，`src/db/` 初始化 SQL，`frontend/` 页面。
- `test/` 包含独立验收宿主、Postman 集合、浏览器回归和合成样本测试。
- [需求与计划](docs/README.md) · [回归结果](docs/06_测试报告.md) · [部署验证](docs/07_部署验证.md)
