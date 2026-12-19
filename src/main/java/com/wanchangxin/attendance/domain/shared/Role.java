package com.wanchangxin.attendance.domain.shared;

/**
 * 根据身份限定数据范围
 */
public enum Role {
  EMPLOYEE,
  SUPERVISOR,
  HR_ADMIN,
  SYS_ADMIN;

  /**
   * 判断是否有公司范围权限
   */
  public boolean global() {
    return this == HR_ADMIN || this == SYS_ADMIN;
  }

  /**
   * 判断角色是否有审批权限
   */
  public boolean approves() {
    return this != EMPLOYEE;
  }
}
