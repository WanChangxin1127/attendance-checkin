package com.wanchangxin.attendance.domain.shared;

import static com.wanchangxin.attendance.domain.shared.Check.require;

/**
 * 当前会话对应的员工和实时权限
 * @param id 员工标识
 * @param departmentId 部门标识
 * @param name 员工姓名
 * @param role 当前角色
 * @param username 登录账号
 */
public record Actor(long id, long departmentId, String name, Role role, String username) {
  /**
   * 检查全公司管理权限
   */
  public void hr() {
    require(role.global(), 403, 5004);
  }

  /**
   * 检查系统管理员权限
   */
  public void admin() {
    require(role == Role.SYS_ADMIN, 403, 5004);
  }

  /**
   * 检查审批权限和部门范围
   * @param department 目标部门
   */
  public void approve(long department) {
    require(role.global() || (role == Role.SUPERVISOR && department == departmentId), 403, 5003);
  }

  /**
   * 生成仅含可信数字标识的数据范围
   */
  public String scope() {
    return role.global()
        ? "1=1"
        : role == Role.SUPERVISOR ? "e.department_id=" + departmentId : "e.id=" + id;
  }
}
