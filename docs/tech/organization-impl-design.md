# 组织员工上下文 · 功能实现设计  v1.2  2026-12-19

- **类型**：Supporting；**错误码号段**：2000–2999

## 1. 代码入口

`src/Api/Routes.cs` 映射 HTTP 接口，主要实现为 Organization、Identity 和 Store。

## 2. 业务规则与数据

org_employee 按工号唯一。离职立即清除令牌，调部门使相关月报失效。org_department 修改时沿父节点回溯，拒绝自引用和环。

本人单独授权当前照片版本，换照或撤回时关闭 org_face_consent 的有效记录。档案只保存照片引用和版本。考勤组修改使用 version 乐观锁并记录变更。

## 3. 回归验证

test/n6/identity.cjs、punch.cjs 覆盖重复工号、部门环、越权授权和换照失效。
