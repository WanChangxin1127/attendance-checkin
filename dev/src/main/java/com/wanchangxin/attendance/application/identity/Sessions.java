package com.wanchangxin.attendance.application.identity;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import com.wanchangxin.attendance.infrastructure.persistence.IdentityMapper;
import com.wanchangxin.attendance.infrastructure.persistence.Store;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * 管理登录失败窗口和不透明会话令牌
 */
@Service
public class Sessions {
  private final Store db;
  private final IdentityMapper mapper;
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

  @Value("${app.demo-password}")
  private String password;

  @Value("${app.login-limit}")
  private int limit;

  @Value("${app.lock-minutes}")
  private int minutes;

  /**
   * 初始化身份服务
   * @param db 持久化服务
   * @param mapper 映射器
   */
  public Sessions(Store db, IdentityMapper mapper) {
    this.db = db;
    this.mapper = mapper;
  }

  @EventListener(ApplicationReadyEvent.class)
  void initialize() {
    if (password.length() >= 10)
      db.update(
          "update sys_user set password_hash=? where password_hash is null and id between 1 and 6",
          encoder.encode(password));
  }

  private String digest(String token) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  /**
   * 解析当前有效身份
   * @param header 登录凭据头
   */
  public Actor current(String header) {
    require(header != null && header.startsWith("Bearer "), 401, 1002);
    var a = mapper.resolve(digest(header.substring(7)));
    require(a != null, 401, 1002);
    return a;
  }

  /**
   * 验证凭据并签发一次性随机令牌
   * @param p 业务参数
   */
  @Transactional(noRollbackFor = Problem.class)
  public Map<String, Object> login(Map<String, Object> p) {
    var u =
        db.first(
            "select u.*, e.status employeeStatus,coalesce(locked_until>UTC_TIMESTAMP(),0) locked"
                + " from sys_user u join org_employee e on e.id=u.employee_id where username=? for"
                + " update",
            text(p, "username"));
    require(!u.isEmpty(), 401, 1001);
    require(
        "ACTIVE".equals(u.get("status")) && "ACTIVE".equals(u.get("employeeStatus")), 403, 1003);
    require(num(u, "locked") == 0, 423, 1004);
    if (u.get("password_hash") == null
        || !encoder.matches(text(p, "password"), Objects.toString(u.get("password_hash"), ""))) {
      int fails = u.get("locked_until") != null ? 1 : num(u, "failed_attempts") + 1;
      db.update(
          "update sys_user set failed_attempts=?,locked_until=if(? >="
              + " ?,timestampadd(minute,?,utc_timestamp()),null) where id=?",
          fails,
          fails,
          limit,
          minutes,
          u.get("id"));
      throw new Problem(
          fails >= limit ? 423 : 401, fails >= limit ? 1004 : 1001, Map.of("minutes", minutes));
    }
    byte[] random = new byte[32];
    new SecureRandom().nextBytes(random);
    String token = HexFormat.of().formatHex(random);
    db.update(
        "update sys_user set token_hash=?,expires_at=utc_timestamp()+interval 8"
            + " hour,failed_attempts=0,locked_until=null where id=?",
        digest(token),
        u.get("id"));
    var a = current("Bearer " + token);
    List<String> menus =
        new ArrayList<>(
            List.of("today", "calendar", "exceptions", "report", "messages", "profile"));
    if (a.role().approves()) menus.add("approval");
    if (a.role().global()) menus.addAll(List.of("organization", "settings"));
    if (a.role() == Role.SYS_ADMIN) menus.add("users");
    return Map.of("token", token, "user", a, "role", a.role(), "menus", menus);
  }

  /**
   * 使当前会话失效
   * @param a 当前操作人
   */
  public void logout(Actor a) {
    db.update("update sys_user set token_hash=null, expires_at=null where employee_id=?", a.id());
  }

  /**
   * 生成账号密码的单向哈希
   * @param raw 原始输入
   */
  public String encode(String raw) {
    valid(raw.length() >= 10 && raw.getBytes(StandardCharsets.UTF_8).length <= 72);
    return encoder.encode(raw);
  }
}
