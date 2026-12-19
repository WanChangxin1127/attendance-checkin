# 技术选型与架构骨架 · 员工考勤打卡系统  v1.1  2026-12-19

> 对应 N2 / DDD 阶段 2。代码组织结构已由用户确认采用**方案 A · 简单分层**（2026-12-19）。

## 1. 选型总述

| 层次 | 选型 | 理由 | 代价 | 回退方案 |
| --- | --- | --- | --- | --- |
| 前端 | Vue3 + Vite + Element Plus | 表格/表单/日历组件齐全，跟做成本低 | 地图需额外接高德 JS API | 可换 Ant Design Vue，组件语义接近 |
| 前端地图 | 高德 JS API | GPS 打点与围栏展示成熟 | 需 Key 与配额 | 降级为静态坐标 + 文本提示 |
| 后端 | Spring Boot 3 + MyBatis-Plus | CRUD 生成快，精力放在考勤规则 | 强依赖 Spring 生态 | 保留分层，换 ORM 不影响 Domain |
| 数据库 | MySQL 8 | 事务与索引满足聚合持久化 | — | 兼容 MariaDB 10.6+ |
| 缓存 | Redis | 排班缓存、幂等 SETNX、配置缓存 | 需处理缓存一致性 | 本地 Caffeine 兜底（仅演示） |
| 定时任务 | `@Scheduled`（本期）+ XXL-JOB 预留 | 单体演示足够，接口预留分布式 | 单机调度 | 切 XXL-JOB 不改业务代码 |
| Excel 导出 | EasyExcel 流式写出 | 避免大数据量 OOM | 依赖阿里生态 | POI SXSSF 兜底 |
| 人脸核身 | 独立活体 + FaceRecognitionDotNet，经 HTTPS 适配 | 本地 1:1 比对 | 需本机防伪与识别模型 | 失败降级 GPS/WiFi + 审计 |
| 智能提醒 | 混元，经 ACL 接入 | 口语化文案 | 网络依赖 | 本地化模板文案 |
| 测试 | JUnit5 + Mockito + Spring Boot Test + Postman | 领域单测与接口冒烟兼顾 | — | — |

## 2. 架构风格

- 采用**六边形 / 整洁架构**：`Domain` 零框架依赖，`Application` 编排用例，`Infrastructure` 实现端口，`Api` 暴露 HTTP 契约。
- 依赖方向：`Domain` ← `Application` ← `Infrastructure` / `Api`；外层可依赖内层，内层禁止依赖外层。
- 聚合边界即事务边界：事务只覆盖单个聚合根的命令处理；跨聚合副作用通过领域事件异步完成。
- 跨上下文禁止直接引用对方内部类型；只允许经 ACL / OHS + PL 或 `domain.shared` 中受控的公共定义。

## 3. 代码组织结构（方案 A · 简单分层）

```
com.wanchangxin.attendance
├── AttendanceApplication.java        # Spring Boot 入口
├── api/                              # Controller、DTO、异常处理器、OpenAPI 配置
│   ├── identity/
│   ├── organization/
│   ├── scheduling/
│   ├── checkin/
│   ├── disposition/
│   └── reporting/
├── application/                      # 用例编排，不含业务规则
│   ├── identity/
│   ├── organization/
│   ├── scheduling/
│   ├── checkin/
│   ├── disposition/
│   └── reporting/
├── domain/                           # 零框架依赖
│   ├── shared/                       # 受控共享内核：BusinessException、ErrorCodes、值对象
│   ├── identity/
│   ├── organization/
│   ├── scheduling/
│   ├── checkin/
│   ├── disposition/
│   └── reporting/
└── infrastructure/                   # MyBatis-Plus Mapper、Redis、外部 ACL 适配
    ├── persistence/
    ├── cache/
    └── acl/
```

**边界纪律**

1. 每个上下文在 `domain` / `application` / `api` 下各有独立子包，禁止跨上下文直接引用内部类型。
2. `domain.shared` 只放无业务规则的公共定义；任何专有逻辑放入即视为滑向大泥球，需回炉。
3. `api` 层 DTO 与 `domain` 实体分离，转换在 `api` 或 `application` 完成，仓储不接收 DTO。
4. 方案 A 物理隔离较弱，靠包结构、代码评审与 ADR 约束；若后续上下文增至 8 个以上或需要独立部署，按 ADR-001 回退条件升级到方案 B。

## 4. 上下文通信与事件

- 所有上下文同进程内运行，跨上下文调用通过 Spring 事件与 ACL 接口，不共享数据库表。
- 领域事件命名 = 聚合名/业务名词 + 过去时，如 `打卡已提交`、`补卡已批准`、`考勤组参数已变更`。
- 事件 schema 版本化，新增字段向后兼容；破坏性变更升版本并保留旧版本过渡期。
- 本期不引入 CQRS / 事件溯源，理由见 `adr/002-no-cqrs-event-sourcing.md`。

## 5. 共享内核（受控）

`domain.shared` 仅允许：

- `BusinessException` 与 `.WithData(key, value)`，只携带 `Code + Data`，不硬编码任何语言文案；
- 按上下文划号段的错误码基座常量；
- 真正跨上下文一致的不可变值对象（如 `WorkDate`、`EmployeeId`）；
- 发布语言（PL）契约记录类型。

变更须走 ADR 并通知所有消费上下文；禁止承载业务规则与专有聚合逻辑。

## 6. 外部 ACL 适配器

| ACL | 用途 | 失败策略 |
| --- | --- | --- |
| `FaceVerificationClient` | 授权后进行活体检测和 1:1 比对 | 仅服务故障或超时切换到 GPS 或可信 WiFi，记录审计 |
| `AiReminderClient` | 异常文案生成 | 不可用 → 本地化模板文案 |
| `AMapClient` | 坐标展示与地址解析 | 不可用 → 仅显示经纬度文本 |

## 7. 非功能落地口径

- 业务异常统一 `Code + Data` → 本地化模板渲染；日志英文，用户文案中文。
- 异步方法带 `Async` 后缀并透传 `CancellationToken`（Java 对应 `CompletableFuture` + 超时/`CancellationToken` 语义由调用方透传超时与中断信号）。
- 编译/构建零警告；一类型一文件；业务枚举用 smart enum 风格（携带行为的枚举类）。
- 敏感数据：人脸特征不落库，视频流即用即弃；只存分数、结果与时间戳。

## 8. 阶段出口标准

| 实现设计 | v1.1 核对重点 |
| --- | --- |
| [身份与权限](identity-access-impl-design.md) | 本人授权、消息隔离、主管范围 |
| [组织员工](organization-impl-design.md) | 照片版本、撤回与重新授权 |
| [排班](scheduling-impl-design.md) | 当日快照、休息区间、指定目标复核 |
| [打卡](checkin-impl-design.md) | 上下班独立、拒绝重打并回显、提前下班、WiFi 和人脸校验 |
| [判定与处置](attendance-disposition-impl-design.md) | 缺卡与旷工互斥、有效工时、换组、站内消息 |
| [报表](reporting-impl-design.md) | 月末快照、刷新失败中止导出、中文表头和数值列 |

- [x] 代码组织结构方案已获用户确认（方案 A）
- [x] 选型总述与决策表已产出
- [x] 重大决策已落 ADR
- [x] 六份上下文实现设计已产出（同目录 `*-impl-design.md`）。
- [x] 2026-12-19，用户确认以上六份 v1.1 实现设计。

> 2026-12-19 用户在确认六份设计后另行要求启动 N5。
