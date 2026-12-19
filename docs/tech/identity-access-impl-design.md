# 身份与权限上下文 · 功能实现设计  v1.1  2026-12-19

- **类型**：Generic；**错误码号段**：1000–1999

## 1. 包路径

```
domain/identity/        UserAccount、Role、UserSession、权限矩阵值对象、AuthErrorCodes
application/identity/   LoginUseCase、AssignRoleUseCase、DisableUserUseCase、CurrentUserQuery
api/identity/           AuthController、UserAdminController、LoginRequest/Response
infrastructure/acl/     OrganizationContextAcl（读 EmployeeId → DepartmentId）
infrastructure/persistence/ SysUserMapper
```

## 2. 关键类职责

- `UserAccount`（聚合根）：维护账号状态与角色，禁止明文密码；`disable()` 使既有会话失效。
- `Role`：smart enum，携带 `code` 与可见菜单/数据范围，不靠散落 `if` 判断。
- `LoginUseCase`：`login(username, password)` → 校验 → 签发令牌 → 返回角色与菜单；业务规则在领域层。
- `CurrentUserQuery`：向其他上下文提供 `CurrentUser { userId, employeeId, role, departmentId }`，经 ACL 调用。
- 授权与消息操作只取当前登录员工 ID，主管和管理员也不能替他人授权或读私人消息。指定调班目标和审批均检查部门范围，停用或调岗后重新校验。
- `AuthController`：只做 HTTP 映射与本地化异常渲染，不含业务判断。

## 3. 持久化与仓储

- 表 `sys_user`：`id, username(uk), password_hash, role, employee_id, status, failed_attempts, locked_until`。
- 仓储接口 `UserAccountRepository` 只返回领域对象；MyBatis-Plus Mapper 在基础设施层实现，DTO 不进仓储。
- 角色变更/账号停用需发布 `用户已禁用` 事件，其他上下文立即失效相关缓存。

## 4. 跨边界

- 向所有上下文暴露 `CurrentUserQuery`（OHS，进程内接口）。
- 依赖组织员工上下文 `OrganizationContextAcl` 获取部门归属，不读其表。

## 5. 技术组件与测试

- Spring Security 或轻量 JWT 工具（本期演示可用 JWT + 拦截器）。
- 测试：密码校验、角色菜单矩阵、停用后令牌失效、登录失败锁定。
