# Developer Guide · Employee Attendance Check-in System

> This project is for non-commercial use only. Commercial use requires separate authorization. See [LICENSE](LICENSE).
>
> This guide is for developers and covers the system name, features, tech stack and deployment.

> Before upgrading an existing database, follow the [migration and backup steps](docs/04_部署计划.md#从-v12-升级). Face check-in requires a geotagged capture within the office fence and a match against the authorized profile photo. If location metadata is missing, retake the photo or choose another method.

## System Name

Employee Attendance Check-in System: a demo attendance management system for employees, department supervisors and HR. It covers the full flow: shift configuration → scheduling → check-in → exception evaluation → makeup request approval → monthly report.

## Features

| Module | Description |
| --- | --- |
| Identity & access | Four roles: employee, department supervisor, HR attendance admin, system admin, with role-based menus and data scope |
| Organization | Departments, employee profiles, private photo uploads, previews, replacement, deletion and individual consent |
| Scheduling | Shift templates (including overnight shifts), schedules, assigned shift swaps and swap request approval |
| Company Wi-Fi | HR and system administrators manage the shared network list under Attendance Settings. Changes take effect immediately. Check-in requires a trusted verification provider and proof from a managed device. |
| Check-in | Geofence, Wi-Fi and face verification; clock-in and clock-out, idempotency and duplicate check-in hints |
| Exceptions & makeup | Late, early leave, missing punch and absenteeism evaluation; in-app reminders; makeup requests with supervisor/HR approval and automatic daily recalculation |
| Monthly report | Department monthly attendance report with streaming Excel export |
| AI capabilities | Face verification (FaceRecognitionDotNet with single-frame anti-spoofing and fallback) and smart reminders, both pluggable |

Demo accounts: employees `employee` / `employee2` / `employee3`, supervisor `manager`, HR `hr`, system admin `admin`. The shared demo password is set via `DEMO_PASSWORD` on first initialization.

All users can change their own password under Personal settings → Change password. Enter the current password and a different new password (at least 10 characters, up to 72 UTF-8 bytes). Saving ends the session. Sign in again with the new password. Changing the environment variable does not reset existing passwords.

## Run locally with Docker

Use Docker with Linux x64 containers, Docker Compose with `--wait` support and PowerShell. Prepare a local configuration file from the repository root.

```powershell
if (!(Test-Path deployments/.env)) { Copy-Item deployments/.env.example deployments/.env }
```

Edit `deployments/.env`. Set unique values for MYSQL_ROOT_PASSWORD, DB_PASSWORD, REDIS_PASSWORD and RABBITMQ_DEFAULT_PASS. Set DEMO_PASSWORD to at least 10 characters. Keep the original database credentials when reusing a volume.

```powershell
powershell -File deployments/deploy.ps1 start
```

The script builds the frontend and backend, starts the app, MySQL, Redis and RabbitMQ, then verifies all four services. It exits with a nonzero code on failure. A fresh volume initializes demo data. Subsequent starts reuse the same Compose project's named volumes. Open [the app](http://127.0.0.1:8080) or [check its health](http://127.0.0.1:8080/actuator/health). Vue and the API share a port.

Run `powershell -File deployments/deploy.ps1 status` to see service status or `powershell -File deployments/deploy.ps1 verify` to repeat the checks. Run `powershell -File deployments/deploy.ps1 stop` to stop the stack and retain the database, photos and other named volumes.

Face verification defaults to disabled. For the real SDK, set FACE_MODE=sdk, FACE_MODELS and PHOTO_STORE. The script selects the SDK overlay automatically and checks that the SDK is ready. The C# library reads models and consented photos from read-only mounts. See [model setup](docs/tech/face-service.md) and [operations](deployments/README.md).

## Build for Windows x64

Vue 3 · TypeScript · Vite · Element Plus · C# · ASP.NET Core 10 Minimal API · Dapper · MySqlConnector · MySQL 8 · Redis 7 · MiniExcel. Use .NET 10 SDK and Node.js 22.12 or newer.

```powershell
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
dotnet build Attendance.slnx -c Release
dotnet publish src/Api -c Release -r win-x64 --no-self-contained -o artifacts/publish
```

The publish folder includes the website, API and face library. Install the ASP.NET Core 10 runtime, supply database and Redis settings through the environment, then run `dotnet artifacts/publish/Attendance.Api.dll`.

## Repository guide

- `src/Api/` contains routes, business logic and background jobs. `src/face/` contains the SDK integration. Database scripts live in `src/db/`.
- `frontend/` contains the Vue application. `test/` includes the isolated test host, Postman collection, browser tests and synthetic fixtures generator.
- [Documentation](docs/README.md) · [Tests](docs/06_测试报告.md) · [Deployment checks](docs/07_部署验证.md)
