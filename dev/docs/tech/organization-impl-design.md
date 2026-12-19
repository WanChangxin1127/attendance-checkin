# 组织员工上下文 · 功能实现设计  v1.1  2026-12-19

- **类型**：Supporting；**错误码号段**：2000–2999

## 1. 包路径

```
domain/organization/        Employee、Department、EmployeeStatus、OrganizationErrorCodes
application/organization/   CreateEmployeeUseCase、UpdateDepartmentUseCase、AssignAttendanceGroupUseCase、EmployeeQuery
api/organization/           EmployeeController、DepartmentController
infrastructure/persistence/ OrgEmployeeMapper、OrgDepartmentMapper
```

## 2. 关键类职责

- `Employee`（聚合根）：维护工号、姓名、部门、状态、`attendanceGroupId`；`resign()` 后不可再被排班。
- `FaceConsentService` 按本人、用途和照片版本核验授权。换照更新版本并撤销旧授权，撤回立即生效。每次核身前复核，只返回短时受控引用，不写入日志。
- `Department`（聚合根）：维护部门树与主管引用，禁止形成环。
- `AssignAttendanceGroupUseCase`：HR 为员工指定考勤组；未指定时写默认组 ID。考勤组参数本身不在本上下文。
- `EmployeeQuery`：向上游提供 `EmployeeId → DepartmentId / ManagerId / AttendanceGroupId`（OHS）。

## 3. 持久化与仓储

- 表 `org_employee`：`id, emp_no(uk), name, department_id, phone, entry_date, status, attendance_group_id`；索引 `idx_dept`、`idx_group`。
- `org_employee` 增加 `photo_ref, photo_version`。`org_face_consent` 保存用途和授权、撤回时间。部门变更事件携带原部门与新部门，换组只更新新判定的参数来源。
- 表 `org_department`：`id, name, parent_id, manager_id`；`parent_id` 建索引并校验无环。
- 仓储只持久化聚合根；部门树查询可返回只读视图，不把 DTO 传入仓储。

## 4. 跨边界

- 上游：身份与权限反查账号状态。
- 下游：排班、打卡、判定、报表经 ACL 读取员工归属；本上下文不读它们的表。
- 员工部门/考勤组变更发布 `员工已调整` 事件，订阅方失效相关缓存。

## 5. 技术组件与测试

- 部门树可用递归 CTE 查询；缓存部门子树按 `departmentId` 为键。
- 测试：工号唯一、离职不可排班、部门无环、考勤组引用有效、脱敏展示。
