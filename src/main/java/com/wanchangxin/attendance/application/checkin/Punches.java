package com.wanchangxin.attendance.application.checkin;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.organization.Directory;
import com.wanchangxin.attendance.application.scheduling.CalendarService;
import com.wanchangxin.attendance.domain.checkin.*;
import com.wanchangxin.attendance.domain.shared.*;
import com.wanchangxin.attendance.infrastructure.acl.Verification;
import com.wanchangxin.attendance.infrastructure.persistence.Store;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@Service
public class Punches {
  private final Store db;
  private final CalendarService calendar;
  private final Directory org;
  private final Clock clock;
  private final Verification verifier;
  private final TransactionTemplate tx;
  private final StringRedisTemplate redis;
  private final ApplicationEventPublisher events;

  // 仅保存短期重试标识，不保留照片。二次提交仍需验证本人授权和围栏。
  private record FallbackKey(long employeeId, PunchDirection direction) {}

  private record Fallback(String id, LocalDate day, long consent, Instant expires) {}

  private final Map<FallbackKey, Fallback> fallbacks = new ConcurrentHashMap<>();

  @Scheduled(fixedDelay = 60000)
  void expireFallbacks() {
    Instant now = clock.instant();
    fallbacks.values().removeIf(f -> !f.expires().isAfter(now));
  }

  /**
   * 初始化打卡服务
   *
   * @param db 持久化服务
   * @param calendar 排班服务
   * @param org 组织服务
   * @param clock 业务时钟
   * @param verifier 核验适配器
   * @param tx 事务模板
   * @param redis 缓存连接
   * @param events 领域事件发布器
   */
  public Punches(
      Store db,
      CalendarService calendar,
      Directory org,
      Clock clock,
      Verification verifier,
      TransactionTemplate tx,
      StringRedisTemplate redis,
      ApplicationEventPublisher events) {
    this.db = db;
    this.calendar = calendar;
    this.org = org;
    this.clock = clock;
    this.verifier = verifier;
    this.tx = tx;
    this.redis = redis;
    this.events = events;
  }

  /**
   * 查询有效班次及双向打卡结果
   *
   * @param a 当前操作人
   */
  public Map<String, Object> view(Actor a) {
    long emp = a.id();
    var day = calendar.active(emp);
    var s = calendar.find(emp, day);
    var g = org.rules(emp);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("workDate", day);
    result.put("shift", s);
    result.put("serverTime", clock.instant());
    result.put("mockFace", verifier.mock());
    result.put("lateGraceMin", s.late() != null ? s.late() : num(g, "late_grace_min"));
    result.put(
        "earlyLeaveThresholdMin",
        s.early() != null ? s.early() : num(g, "early_leave_threshold_min"));
    result.put("radius", g.get("geofence_radius_meters"));
    result.put("office", org.fence());
    result.put(
        "records",
        db.rows(
            "select id,direction,check_time checkTime,check_type checkType,status,face_score"
                + " faceScore from chk_attendance_record where employee_id=? and work_date=? and"
                + " valid_direction is not null order by check_time",
            emp,
            day));
    return result;
  }

  /**
   * 提交打卡并按班次方向去重
   *
   * @param a 当前操作人
   * @param p 业务参数
   */
  public Map<String, Object> punch(Actor a, Map<String, Object> p) {
    LocalDate day = calendar.active(a.id());
    if (p.containsKey("workDate"))
      require(day.equals(LocalDate.parse(text(p, "workDate"))), 409, 4001);
    var dir = PunchDirection.valueOf(text(p, "direction"));
    String key = "week01:punch:" + a.id() + ":" + day + ":" + dir;
    String owner = UUID.randomUUID().toString();
    boolean acquired = false;
    try {
      try {
        acquired =
            Boolean.TRUE.equals(
                redis.opsForValue().setIfAbsent(key, owner, Duration.ofSeconds(10)));
      } catch (org.springframework.dao.DataAccessException ignored) {
      }
      if (!acquired) { // 未拿到短锁时仍走数据库串行校验，代理重试不会写出第二条有效卡
        LoggerFactory.getLogger(getClass()).debug("Checking authoritative punch row for {}", key);
      }
      return tx.execute(status -> submit(a, p, day, dir));
    } finally {
      if (acquired)
        try {
          redis.execute(
              new org.springframework.data.redis.core.script.DefaultRedisScript<Long>(
                  "if redis.call('get',KEYS[1]) == ARGV[1] then return redis.call('del',KEYS[1])"
                      + " else return 0 end",
                  Long.class),
              List.of(key),
              owner);
        } catch (org.springframework.dao.DataAccessException ignored) {
        }
    }
  }

  private Map<String, Object> submit(
      Actor a, Map<String, Object> p, LocalDate day, PunchDirection dir) {
    long emp = a.id();
    String method = text(p, "checkType");
    valid(Set.of("GPS", "WIFI", "FACE").contains(method));
    // 锁定员工后再读原卡，数据库唯一方向约束独立于缓存
    var employee =
        db.first(
            "select photo_version from org_employee where id=? and status='ACTIVE' for" + " update",
            emp);
    require(!employee.isEmpty(), 403, 2001);
    var s = calendar.find(emp, day);
    var g = org.rules(emp);
    var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
    var time = LocalDateTime.ofInstant(now, ZONE);
    var old =
        db.first(
            "select * from chk_attendance_record where employee_id=? and work_date=? and"
                + " valid_direction=? for update",
            emp,
            day,
            dir.name());
    if (!old.isEmpty()) {
      Instant first = instant(old.get("check_time"));
      if (method.equals(old.get("requested_type"))
          && now.isBefore(first.plusSeconds(60L * num(g, "idempotency_window_min"))))
        return Map.of(
            "id",
            old.get("id"),
            "code",
            4004,
            "checkTime",
            first,
            "direction",
            dir,
            "status",
            old.get("status"));
      throw new Problem(409, 4005, Map.of("direction", dir, "originalCheckTime", first));
    }
    if (dir.needsConfirmation(time, s.finish(day))
        && !Boolean.TRUE.equals(p.get("earlyOutConfirmed"))) {
      long seconds = Duration.between(time, s.finish(day)).toSeconds();
      int threshold = s.early() != null ? s.early() : num(g, "early_leave_threshold_min");
      throw new Problem(
          409,
          4006,
          Map.of(
              "minutes",
              (seconds + 59) / 60,
              "threshold",
              threshold,
              "early",
              seconds > threshold * 60L));
    }
    String actual = method, ssid = null;
    Double score = null;
    if (method.equals("FACE")) {
      var authorized =
          db.first(
              "select c.id,e.photo_ref from org_face_consent c join org_employee e on"
                  + " e.id=c.employee_id and e.photo_version=c.photo_version where c.employee_id=?"
                  + " and c.revoked_at is null and e.photo_ref is not null for update",
              emp);
      require(!authorized.isEmpty(), 403, 4009);
      var key = new FallbackKey(emp, dir);
      long consent = id(authorized, "id");
      if (p.containsKey("fallbackId")) {
        var f = fallbacks.get(key);
        valid(
            f != null
                && f.id().equals(text(p, "fallbackId"))
                && f.day().equals(day)
                && f.consent() == consent
                && f.expires().isAfter(now)
                && p.containsKey("lat")
                && p.containsKey("lng")
                && !p.containsKey("wifiProof"));
        fallbacks.remove(key, f);
      } else {
        fallbacks.remove(key);
        score =
            verifier.face(
                emp, text(authorized, "photo_ref"), Objects.toString(p.get("capture"), ""));
      }
      if (score == null) {
        actual = p.containsKey("wifiProof") ? "WIFI" : "GPS";
        LoggerFactory.getLogger(getClass())
            .warn("Face service fallback employee={} method={}", emp, actual);
        if (!p.containsKey("lat") && !p.containsKey("wifiProof")) {
          var fallback =
              new Fallback(UUID.randomUUID().toString(), day, consent, now.plusSeconds(120));
          fallbacks.put(key, fallback);
          throw new Problem(422, 4010, Map.of("fallbackId", fallback.id()));
        }
      } else {
        require(score >= 0 && score <= 1, 403, 4003);
        if (score < decimal(g, "face_score_threshold"))
          throw new Problem(403, 4003, Map.of("reason", "LOW_SCORE"));
      }
    }
    if (actual.equals("WIFI")) ssid = verifier.wifi(Objects.toString(p.get("wifiProof"), ""), emp);
    if (actual.equals("GPS")) {
      double lat = decimal(p, "lat"), lng = decimal(p, "lng");
      valid(Math.abs(lat) <= 90 && Math.abs(lng) <= 180);
      var office = org.fence();
      if (!new Geofence(
              decimal(office, "lat"), decimal(office, "lng"), num(g, "geofence_radius_meters"))
          .contains(lat, lng)) throw new Problem(403, 4002, Map.of("status", "REJECTED"));
    }
    String state = method.equals(actual) ? "VALID" : "DEGRADED";
    long key =
        db.insert(
            "insert into"
                + " chk_attendance_record(employee_id,work_date,direction,check_time,requested_type,check_type,wifi_ssid,face_score,status,idempotency_key)"
                + " values(?,?,?,?,?,?,?,?,?,?)",
            emp,
            day,
            dir.name(),
            java.sql.Timestamp.from(now),
            method,
            actual,
            ssid,
            score,
            state,
            emp + ":" + day + ":" + dir);
    events.publishEvent(new PunchSaved(emp, day));
    LoggerFactory.getLogger(getClass())
        .info("Punch saved id={} direction={} result={}", key, dir, state);
    return Map.of(
        "id", key, "checkTime", now, "direction", dir, "status", state, "checkType", actual);
  }
}
