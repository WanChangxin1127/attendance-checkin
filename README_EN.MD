# Developer Guide · Employee Attendance Check-in System

> This project is for non-commercial use only. Commercial use requires separate authorization. See [LICENSE](LICENSE).
>
> One System a Week · Week 01 · Employee Attendance Check-in System (`week-01-attendance-checkin`)
> This guide is for developers and covers the system name, features, tech stack and deployment.

## System Name

Employee Attendance Check-in System: a demo attendance management system for employees, department supervisors and HR. It covers the full flow: shift configuration → scheduling → check-in → exception evaluation → makeup request approval → monthly report.

## Features

| Module | Description |
| --- | --- |
| Identity & access | Four roles: employee, department supervisor, HR attendance admin, system admin, with role-based menus and data scope |
| Organization | Departments, employee profiles, attendance group membership and face-photo consent |
| Scheduling | Shift templates (including overnight shifts), schedules, assigned shift swaps and swap request approval |
| Check-in | Geofence, Wi-Fi and face verification; clock-in and clock-out, idempotency and duplicate check-in hints |
| Exceptions & makeup | Late, early leave, missing punch and absenteeism evaluation; in-app reminders; makeup requests with supervisor/HR approval and automatic daily recalculation |
| Monthly report | Department monthly attendance report with streaming Excel export |
| AI capabilities | Face verification (EasyAi-Face, degradable) and smart reminders, both pluggable |

Demo accounts: employees `employee` / `employee2` / `employee3`, supervisor `manager`, HR `hr`, system admin `admin`. The shared demo password is set via `DEMO_PASSWORD` on first initialization.

## Tech Stack

| Layer | Choice |
| --- | --- |
| Frontend | Vue 3 + TypeScript + Vite + Element Plus |
| Backend | Spring Boot 3 + MyBatis-Plus (single Maven module) |
| Database | MySQL 8 (18 tables; schema and seed data under `dev/src/main/resources/db/`) |
| Cache | Redis (schedule cache, idempotency, config cache) |
| Scheduling | Spring `@Scheduled` |
| Export | EasyExcel |
| Face verification | EasyAi-Face (standalone Java service; `FACE_MODE=disabled / mock / sdk`) |
| Runtime | JDK 21, Maven 3.9, Node.js 22.12+, MySQL 8, Redis |

## Deployment

### Scripted deployment (recommended)

Prerequisites: JDK 21, Maven 3.9, Node.js 22, MySQL 8 and Redis running, with an isolated `attendance` database and account prepared as described in the [deployment plan](docs/04_部署计划.md).

Run from the project root:

```powershell
Copy-Item dev/deployments/.env.example dev/deployments/.env
# Edit dev/deployments/.env and fill in DB_USER / DB_PASSWORD / DEMO_PASSWORD; never commit .env

powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 build
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 start
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 verify
powershell -ExecutionPolicy Bypass -File dev/deployments/deploy.ps1 stop
```

Supported actions: `build` / `start` / `stop` / `restart` / `status` / `verify`. Services start in the order `MySQL → Redis → face service (optional) → backend → frontend`. Default URLs: backend `http://127.0.0.1:8080`, frontend `http://127.0.0.1:5173`. See the [deployment scripts guide](deployments/README.md) for settings and troubleshooting.

### Manual startup

```powershell
$env:DB_USER = 'attendance'
$env:DB_PASSWORD = Read-Host 'MySQL password' -MaskInput
$env:DEMO_PASSWORD = Read-Host 'Demo password for first init, at least 10 chars' -MaskInput
$env:DB_INIT = 'always'
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:FACE_MODE = 'mock'
mvn -f dev/pom.xml clean package
java "-Duser.timezone=UTC" -jar dev/target/attendance-1.0.0.jar

npm.cmd --prefix dev/frontend ci
npm.cmd --prefix dev/frontend run dev
```

Face verification is disabled by default; see the [EasyAi-Face guide](docs/tech/face-service.md) to enable the real SDK and single-frame anti-spoofing model.

## Directory Layout

```
dev/
├── README.MD          # Chinese developer guide
├── README_EN.MD       # This file
├── LICENSE            # License: PolyForm NC 1.0.0
├── .gitignore         # Ignore rules
├── docs/              # Product and process documents (PRD, plans, reports)
├── src/               # Backend source (face verification service under src/face)
├── test/              # Test scripts and Postman collection
├── frontend/          # Frontend source
├── deployments/       # Deployment scripts and env template
└── pom.xml            # Backend Maven entry
```

## Documents

- [Detailed requirements (N1)](docs/01_详细需求.md)
- [Development plan (N2)](docs/02_开发计划.md)
- [Test plan (N3)](docs/03_测试计划.md)
- [Deployment plan (N4)](docs/04_部署计划.md)
- [Document index](docs/README.md)
