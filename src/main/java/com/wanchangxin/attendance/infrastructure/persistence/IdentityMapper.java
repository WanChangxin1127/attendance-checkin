package com.wanchangxin.attendance.infrastructure.persistence;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

/**
 * 按有效会话查询实时身份
 */
@Mapper
public interface IdentityMapper {
  /**
   * 解析会话并读取实时角色
   *
   * @param hash 令牌摘要
   */
  @Select(
      "select e.id,e.department_id departmentId,e.name,u.role,u.username from sys_user u join"
          + " org_employee e on u.employee_id=e.id where u.token_hash=#{hash} and"
          + " expires_at>UTC_TIMESTAMP() and u.status='ACTIVE' and e.status='ACTIVE'")
  Actor resolve(@Param("hash") String hash);
}
