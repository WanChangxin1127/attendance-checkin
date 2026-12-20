# 本地 Docker 部署与维护

所有命令从仓库根目录运行。需要支持 Linux x64 容器的 Docker 和 Compose v2，首次构建需访问镜像仓库、Ubuntu 软件源、NuGet 和 npm。宿主机无需额外安装开发工具链。

## 照片管理与旧卷升级

首次启动自动创建私有卷 `managed_photos`。`PHOTO_STORE` 仅用于旧版只读照片。关闭核身但需要旧照片时，使用部署脚本或叠加 `docker-compose.legacy.yml`。新上传的照片不需要人工复制。

**已有数据库须先停写并备份**，按[升级与回滚步骤](../docs/04_部署计划.md#从-v12-升级)执行 `src/db/migrations/1.3-photo.sql`，核对三列后再启动。应用启动会检查结构与新卷读写权限。备份时数据库、私有照片卷和旧照片目录保持同一恢复点。

## 并行预览

有旧版运行时，可使用独立项目 attendance13，执行 `pwsh -File deployments/preview.ps1 start`，访问 [本机预览](http://127.0.0.1:18080/)。首次运行前按下节准备本地配置。模型和旧照目录只读，账号初始密码取 DEMO_PASSWORD。新版自有数据库和卷，不会复用原实例已修改的账号或考勤记录。检查用 `pwsh -File deployments/preview.ps1 verify`，停止用 `pwsh -File deployments/preview.ps1 stop`。

## 1. 准备配置

首次安装执行 `Copy-Item deployments/.env.example deployments/.env`。保留已有配置，填入独立密码，避免使用样例值。脚本优先读取当前进程中的变量。不要提交 .env。

| 变量 | 作用 |
| --- | --- |
| MYSQL_ROOT_PASSWORD、DB_USER、DB_PASSWORD | MySQL 管理密码、应用用户名和密码。已有卷保留原密码 |
| REDIS_PASSWORD、RABBITMQ_DEFAULT_USER、RABBITMQ_DEFAULT_PASS | 缓存与消息中间件凭据 |
| DEMO_PASSWORD | 初始化空密码的演示账号，至少 10 字符，最多 72 个 UTF-8 字节 |
| PORT | 页面与 API 共用端口，默认 8080 |
| DB_PORT、REDIS_PORT、RABBITMQ_PORT、RABBITMQ_MANAGEMENT_PORT | 宿主机回环端口，默认 13306、16379、5673、15673 |
| FACE_MODE | 默认 disabled。sdk 需要下述挂载。mock 仅限 ASPNETCORE_ENVIRONMENT=Development |
| WIFI_PROVIDER、WIFI_SECRET、WIFI_ALLOWLIST | 可信核验 HTTPS 地址、服务令牌、首次启动导入的逗号分隔 SSID。后续通过考勤设置维护 |
| REMINDER_URL、HUNYUAN_KEY | 可选 HTTPS 提醒接口及密钥，失败时采用本地模板 |
| OPENAPI_ENABLED | 设置 true 后访问 /v3/api-docs，默认关闭 |

## 2. 启动与验证

```powershell
docker compose --env-file deployments/.env -f deployments/docker-compose.yml up -d --build --wait
docker compose --env-file deployments/.env -f deployments/docker-compose.yml ps
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

打开 [打卡页](http://127.0.0.1:8080)。使用 employee、manager、hr 或 admin 和首次配置的密码。新卷自动导入建表与演示数据，包括初始化日及次日排班。以后可用 hr 批量排班。状态 UP 表示应用可访问数据库。face 显示 disabled、mock、ready 或 unavailable。

真实模式先按[模型说明](../docs/tech/face-service.md)配置 FACE_MODE=sdk、FACE_MODELS 和 PHOTO_STORE。下列命令在应用中直接加载 C# 类库，模型与底图目录只读。

```powershell
docker compose --env-file deployments/.env -f deployments/docker-compose.yml -f deployments/docker-compose.sdk.yml up -d --build --wait
```

PowerShell 脚本根据 FACE_MODE 自动叠加配置。可通过 `-EnvFile` 指定本地配置文件。

```powershell
pwsh -File deployments/deploy.ps1 start
pwsh -File deployments/deploy.ps1 verify
pwsh -File deployments/deploy.ps1 status
pwsh -File deployments/deploy.ps1 stop
```

另支持 build、restart、infra-up、infra-down。stop 使用 down 保留命名卷。仅更新应用可使用同一配置执行 `up -d --build --wait --no-deps app`。RabbitMQ 保留在本地栈中，业务事件由进程内处理。只在本机开放端口。

## 3. 升级、排错与回滚

- 升级前保存原配置、镜像标签及数据库备份。保持 Compose 项目名 attendance 和原卷名。新版沿用 18 张表和原有密码。历史演示库若出现中文乱码，先备份并核对 [修复 SQL](repair-demo-utf8.sql)，在目标库用 UTF-8 客户端执行一次。该脚本只匹配固定种子的 ID 与错误编码字节。新库无需执行。
- 页面打不开时先检查 ps、`docker compose --env-file deployments/.env -f deployments/docker-compose.yml logs --tail 80 app` 和端口冲突。数据库无法认证时核对旧卷密码。模型不可用时检查只读路径、模型摘要与文件权限。
- 回滚时恢复旧部署文件、配置与镜像，使用原 Compose 参数执行 `up -d --no-build --wait`。若只需关闭人脸，将 FACE_MODE 改回 disabled，按基础命令重建。禁止用删除数据卷的方式排错。

## 4. 本机开发与打包

准备 .NET 10 SDK、Node.js 22.12+，用 infra-up 启动中间件。以进程环境变量提供 DB_HOST、DB_PORT、DB_USER、DB_PASSWORD、REDIS_HOST、REDIS_PORT、REDIS_PASSWORD、DEMO_PASSWORD。宿主机直连时使用 127.0.0.1 和映射端口。应用不会自行读取 Compose 的 .env 文件。DB_INIT 默认 never，仅全新独立开发库可设 always。

```powershell
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
dotnet build Attendance.slnx -c Release
dotnet publish src/Api -c Release -r win-x64 --no-self-contained -o artifacts/publish
dotnet artifacts/publish/Attendance.Api.dll
```

开发时可改用 `dotnet run --project src/Api` 和 `npm.cmd --prefix frontend run dev`，前端开发端口 5173，API_TARGET 默认 http://127.0.0.1:8080。

## 公司 WiFi

应用启动时从 src/db/wifi.sql 建立名单与变更审计表，首次部署或升级需要建表权限。首次启动按逗号拆分 WIFI_ALLOWLIST，去除首尾空白、空项及完全相同的重复项。非法项会中止导入并提示序号，修正后再启动。初始化后仅从数据库读取，删空也不会重新导入。使用 hr 或 admin 登录「考勤设置 → 公司 WiFi」，添加、编辑、停用或删除全公司共用的网络。名称区分大小写，变更保存即生效。

企业终端通过 window.attendanceNetwork.getProof() 返回本次凭据。服务端向 WIFI_PROVIDER 发送 HTTPS POST，提交 proof 和 employeeId，配置令牌时使用 Bearer 鉴权。仅接受核验通过的 { "verified": true, "ssid": "Office" } 且名称精确匹配启用项。服务地址配置状态不代表终端已接入。缺少可信凭据时可改用 GPS，不接受员工手填网络名。不要把 WiFi 密码填入上述变量。
