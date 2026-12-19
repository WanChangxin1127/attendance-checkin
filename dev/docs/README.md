# 第 01 周 · 员工考勤打卡系统 · 文档索引

本目录是项目的产品与 DDD 文档基地。所有阶段产物按「以限界上下文为中心」组织；一个上下文一份文档，文档自带该上下文的领域模型（后续阶段 3 产出）。

## 阶段进度

| 阶段 | 状态 | 产物 |
| --- | --- | --- |
| 阶段 0 · 准备与对齐 | 已完成 | 本文件、`glossary.md`、目录骨架 |
| N1 / 阶段 1 · 详细需求（PRD） | v1.1 已完成 | `01_详细需求.md`、`prd/00-prd-overview.md`、`prd/*-prd.md` |
| G1 需求确认 | v1.1 已通过 | 原三轮及八组补充规则和验收标准均已确认 |
| N2 / 阶段 2 · 开发计划与技术选型 | v1.1 已完成（方案 A 简单分层） | `02_开发计划.md`、`tech/01-tech-selection.md`、`tech/adr/`、`tech/<上下文>-impl-design.md` |
| N3 · 测试计划 | v1.1 已完成 | `03_测试计划.md` |
| N4 · 部署计划 | v1.1 已完成 | `04_部署计划.md` |
| 阶段 3 · 领域建模 | 未开始 | `domain/00-context-map.md`、`domain/<上下文>-context.md` |
| 阶段 4 · 任务分解 | 未开始 | `tasks/01-task-breakdown.md`、`tasks/02-traceability.md` |
| N5 · 编码实现 | 已完成 | [编码与自测](05_编码与自测.md)，前后端、SQL、Postman 集合与冒烟脚本 |
| N6 · 测试执行 | 隔离回归与 FaceRecognitionDotNet 实测通过 | [测试报告](06_测试报告.md) · [Newman 结果](../test/n6/newman-results.json) |
| N7 · 部署与演示 | 已通过 | [部署验证](07_部署验证.md) |
| N8 · 代码交付 | 仅本地提交 | main，已配置双 SSH 远程，未推送 |
| N9–N14 | 未开始 | — |

## 文档索引

### 需求基线（N1）

- `01_详细需求.md`：N1 详细需求入口，含角色权限矩阵、业务流程、全局 NFR、AI 能力与降级策略、验收索引
- `prd/00-prd-overview.md`：PRD 总览，含上下文清单、范围、统一语言快照、跨上下文依赖、全局验收与非功能基线
- `prd/identity-access-prd.md`：身份与权限上下文
- `prd/organization-prd.md`：组织员工上下文
- `prd/scheduling-prd.md`：排班上下文
- `prd/checkin-prd.md`：打卡上下文
- `prd/attendance-disposition-prd.md`：考勤判定与处置上下文
- `prd/reporting-prd.md`：报表上下文

### 编码前核对

- [补充确认清单](prd/00-prd-overview.md#6-补充确认清单)记录已确认的 8 组规则。
- [执行卡](执行卡.md)记录进度和实现设计的确认状态。

### 计划基线（N2-N4）

- [开发计划 v1.1](02_开发计划.md) 明确 18 张表、22 个核心接口、错误码、任务与依赖。
- [测试计划 v1.1](03_测试计划.md) 包含 28 个核心场景和 49 个模块用例，N6 执行。
- [部署计划 v1.1](04_部署计划.md) 包含新库初始化、存量升级、验证与回滚，N7 执行。
- `tech/01-tech-selection.md`：技术选型决策表、架构骨架、代码组织结构
- `tech/adr/001` ~ `005`：代码组织、不引入 CQRS/ES、考勤组聚合、幂等、人脸降级
- [六份实现设计 v1.1](tech/01-tech-selection.md#8-阶段出口标准) 已于 2026-12-19 全部确认，同日按用户要求启动 N5。

### 贯穿物

- `glossary.md`：统一语言词典（随全阶段持续更新）

### 后续阶段预留


- `domain/`：Context Map 与各上下文领域模型（阶段 3）
- `tasks/`：任务分解与可追溯性矩阵（阶段 4）
- `retrospective/`：模型回顾与复盘（N14 阶段 7）

## 原始输入

- [第 01 周开发计划](../../../plans/第01周开发计划.md)
