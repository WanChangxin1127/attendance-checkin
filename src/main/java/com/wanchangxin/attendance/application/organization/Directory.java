package com.wanchangxin.attendance.application.organization;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.identity.Sessions;
import com.wanchangxin.attendance.application.scheduling.CalendarService;
import com.wanchangxin.attendance.domain.shared.*;
import com.wanchangxin.attendance.infrastructure.persistence.ReadCache;
import com.wanchangxin.attendance.infrastructure.persistence.Store;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Service
public class Directory {
  private final Store db;
  private final Sessions sessions;
  private final CalendarService json;
  private final ReadCache cache;
  private final ObjectMapper mapper;

  /**
   * 初始化员工目录服务
   * @param db 持久化服务
   * @param sessions 会话服务
   * @param json 数据序列化服务
   * @param cache 读取缓存
   * @param mapper 映射器
   */
  public Directory(
      Store db, Sessions sessions, CalendarService json, ReadCache cache, ObjectMapper mapper) {
    this.db = db;
    this.sessions = sessions;
    this.json = json;
    this.cache = cache;
    this.mapper = mapper;
  }

  /**
   * 按部门权限返回员工列表
   * @param a 当前操作人
   */
  public Object employees(Actor a) {
    String phone =
        a.role().approves() ? "e.phone" : "concat(left(e.phone,3),'****',right(e.phone,4))";
    return db.rows(
        "select e.id,e.name,e.emp_no empNo,e.department_id departmentId,d.name"
            + " department,e.attendance_group_id groupId,e.status,e.entry_date entryDate,"
            + phone
            + " phone,e.photo_version photoVersion from org_employee e join org_department d on"
            + " e.department_id=d.id where "
            + a.scope()
            + " order by e.id");
  }

  /**
   * 查询组织部门
   * @param a 当前操作人
   */
  public Object departments(Actor a) {
    return db.rows(
        "select * from org_department "
            + (a.role().global() ? "" : "where id=" + a.departmentId()));
  }

  /**
   * 保存部门并防止循环引用
   * @param a 当前操作人
   * @param p 业务参数
   */
  @Transactional
  public void department(Actor a, Map<String, Object> p) {
    a.hr();
    Long parent = p.get("parentId") == null ? null : id(p, "parentId");
    long key = p.get("id") == null ? 0 : id(p, "id");
    Set<Long> seen = new HashSet<>();
    for (Long n = parent; n != null; ) {
      valid(n != key && seen.add(n));
      var row = db.first("select parent_id from org_department where id=? for update", n);
      valid(!row.isEmpty());
      n = row.get("parent_id") == null ? null : id(row, "parent_id");
    }
    if (key == 0)
      db.update(
          "insert into org_department(name,parent_id,manager_id) values(?,?,?)",
          text(p, "name"),
          parent,
          p.get("managerId"));
    else
      db.update(
          "update org_department set name=?,parent_id=?,manager_id=? where id=?",
          text(p, "name"),
          parent,
          p.get("managerId"),
          key);
  }

  /**
   * 维护员工及组织归属
   * @param a 当前操作人
   * @param p 业务参数
   */
  @Transactional
  public void employee(Actor a, Map<String, Object> p) {
    a.hr();
    long key = p.get("id") == null ? 0 : id(p, "id"), department = id(p, "departmentId");
    String no = text(p, "empNo"), name = text(p, "name");
    require(
        db.first("select id from org_employee where emp_no=? and id<>?", no, key).isEmpty(),
        409,
        2003);
    valid(!db.first("select id from org_department where id=?", department).isEmpty());
    if (key == 0) {
      db.update(
          "insert into org_employee(emp_no,name,department_id,phone,entry_date) values(?,?,?,?,?)",
          no,
          name,
          department,
          p.get("phone"),
          p.getOrDefault("entryDate", LocalDate.now(ZONE)));
      return;
    }
    String state = text(p, "status");
    valid(Set.of("ACTIVE", "RESIGNED").contains(state));
    var old = db.first("select department_id from org_employee where id=? for update", key);
    require(!old.isEmpty(), 404, 2001);
    db.update(
        "update org_employee set emp_no=?,name=?,department_id=?,phone=?,status=? where id=?",
        no,
        name,
        department,
        p.get("phone"),
        state,
        key);
    if (!state.equals("ACTIVE"))
      db.update("update sys_user set token_hash=null where employee_id=?", key);
    if (id(old, "department_id") != department)
      db.update(
          "update rep_monthly_report set need_recompute=1,revision=revision+1 where department_id"
              + " in(0,?,?)",
          old.get("department_id"),
          department);
  }

  /**
   * 列出账号和角色
   * @param a 当前操作人
   */
  public Object users(Actor a) {
    a.admin();
    return db.rows(
        "select u.id,u.username,u.employee_id employeeId,u.role,u.status,e.name from sys_user u"
            + " join org_employee e on e.id=u.employee_id");
  }

  /**
   * 新增账号或更新权限
   * @param a 当前操作人
   * @param p 业务参数
   */
  @Transactional
  public void user(Actor a, Map<String, Object> p) {
    a.admin();
    long emp = id(p, "employeeId");
    valid(emp != a.id());
    String role = Role.valueOf(text(p, "role")).name();
    String state = text(p, "status");
    valid(Set.of("ACTIVE", "DISABLED").contains(state));
    if (p.get("id") == null)
      db.update(
          "insert into sys_user(username,password_hash,employee_id,role,status) values(?,?,?,?,?)",
          text(p, "username"),
          sessions.encode(text(p, "password")),
          emp,
          role,
          state);
    else
      db.update(
          "update sys_user set role=?,status=?,token_hash=null where id=? and employee_id=?",
          role,
          state,
          id(p, "id"),
          emp);
  }

  /**
   * 读取档案照片授权状态
   * @param a 当前操作人
   */
  public Object profile(Actor a) {
    return db.first(
        "select e.photo_version photoVersion,e.photo_ref is not null hasPhoto,exists(select 1 from"
            + " org_face_consent c where c.employee_id=e.id and c.photo_version=e.photo_version and"
            + " revoked_at is null) granted from org_employee e where e.id=?",
        a.id());
  }

  /**
   * 更新当前照片的核身授权
   * @param a 当前操作人
   * @param version 照片版本
   * @param granted 是否授权
   */
  @Transactional
  public Object consent(Actor a, int version, boolean granted) {
    var row =
        db.first("select photo_version,photo_ref from org_employee where id=? for update", a.id());
    require(row.get("photo_ref") != null && num(row, "photo_version") == version, 409, 2002);
    db.update(
        "update org_face_consent set revoked_at=utc_timestamp() where employee_id=? and revoked_at"
            + " is null",
        a.id());
    if (granted)
      db.update(
          "insert into org_face_consent(employee_id,photo_version,purpose,granted_at)"
              + " values(?,?,'ATTENDANCE',utc_timestamp())",
          a.id(),
          version);
    return profile(a);
  }

  /**
   * 更换照片引用并撤销旧授权
   * @param a 当前操作人
   * @param emp 员工标识
   * @param ref 受控引用
   */
  @Transactional
  public void photo(Actor a, long emp, String ref) {
    a.hr();
    valid(ref.matches("[A-Za-z0-9_-]{1,100}"));
    require(
        db.update(
                "update org_employee set photo_ref=?,photo_version=photo_version+1 where id=?",
                ref,
                emp)
            == 1,
        404,
        2001);
    db.update(
        "update org_face_consent set revoked_at=utc_timestamp() where employee_id=? and revoked_at"
            + " is null",
        emp);
  }

  /**
   * 列出考勤组
   * @param a 当前操作人
   */
  public Object groups(Actor a) {
    a.hr();
    return db.rows("select * from disp_attendance_group order by id");
  }

  /**
   * 更新员工的考勤组归属
   * @param a 当前操作人
   * @param emp 员工标识
   * @param group 考勤组标识
   */
  @Transactional
  public void changeGroup(Actor a, long emp, Long group) {
    a.hr();
    if (group != null)
      valid(!db.first("select id from disp_attendance_group where id=?", group).isEmpty());
    require(
        db.update("update org_employee set attendance_group_id=? where id=?", group, emp) > 0,
        404,
        2001);
  }

  /**
   * 按版本修改考勤组并记录审计
   * @param a 当前操作人
   * @param key 目标标识
   * @param p 业务参数
   */
  @Transactional
  public void group(Actor a, Long key, Map<String, Object> p) {
    a.hr();
    String name = text(p, "name");
    int late = num(p, "lateGraceMin"),
        early = num(p, "earlyLeaveThresholdMin"),
        due = num(p, "missingPunchWindowMin"),
        radius = num(p, "geofenceRadiusMeters"),
        window = num(p, "idempotencyWindowMin");
    double score = decimal(p, "faceScoreThreshold");
    boolean def = Boolean.TRUE.equals(p.get("isDefault"));
    require(
        late >= 0
            && late <= 720
            && early >= 0
            && early <= 720
            && due >= 0
            && due <= 1440
            && radius > 0
            && radius <= 100000
            && window > 0
            && window <= 1440
            && score >= 0
            && score <= 1,
        400,
        5005);
    var old =
        key == null
            ? Map.of()
            : db.first("select * from disp_attendance_group where id=? for update", key);
    if (key != null) require(!old.isEmpty(), 404, 5005);
    if (!old.isEmpty()) {
      old.remove("audit");
      require(def || !Boolean.TRUE.equals(old.get("is_default")), 400, 5005);
    }
    if (def)
      db.update(
          "update disp_attendance_group set is_default=0,version=version+1 where is_default=1 and"
              + " id<>?",
          key == null ? 0 : key);
    String log =
        json.encode(Map.of("operator", a.id(), "time", Instant.now(), "before", old, "after", p));
    if (key == null)
      db.update(
          "insert into"
              + " disp_attendance_group(name,late_grace_min,early_leave_threshold_min,missing_punch_window_min,geofence_radius_meters,face_score_threshold,idempotency_window_min,is_default,audit)"
              + " values(?,?,?,?,?,?,?,?,json_array(cast(? as json)))",
          name,
          late,
          early,
          due,
          radius,
          score,
          window,
          def,
          log);
    else
      require(
          db.update(
                  "update disp_attendance_group set"
                      + " name=?,late_grace_min=?,early_leave_threshold_min=?,missing_punch_window_min=?,geofence_radius_meters=?,face_score_threshold=?,idempotency_window_min=?,is_default=?,audit=json_array_append(coalesce(audit,json_array()),'$',cast(?"
                      + " as json)),version=version+1 where id=? and version=?",
                  name,
                  late,
                  early,
                  due,
                  radius,
                  score,
                  window,
                  def,
                  log,
                  key,
                  num(p, "version"))
              == 1,
          409,
          5006);
    if (key != null) cache.invalidate("group:" + key);
  }

  /**
   * 按员工归属解析生效规则
   * @param emp 员工标识
   */
  public Map<String, Object> rules(long emp) {
    var source =
        db.first(
            "select coalesce(attendance_group_id,(select id from disp_attendance_group where"
                + " is_default=1)) gid from org_employee where id=?",
            emp);
    require(!source.isEmpty(), 404, 2001);
    long group = id(source, "gid");
    String key = "group:" + group;
    String raw = cache.get(key);
    if (raw != null)
      try {
        return mapper.readValue(
            raw, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
      } catch (java.io.IOException bad) {
        cache.invalidate(key);
      }
    var r = db.first("select * from disp_attendance_group where id=?", group);
    r.remove("audit");
    require(!r.isEmpty(), 404, 2001);
    cache.put(key, json.encode(r));
    return r;
  }

  /**
   * 读取或维护办公点围栏
   */
  public Map<String, Object> fence() {
    return db.first("select * from chk_geofence_config where id=1");
  }

  /**
   * 读取或维护办公点围栏
   * @param a 当前操作人
   * @param p 业务参数
   */
  public void fence(Actor a, Map<String, Object> p) {
    a.hr();
    double lat = decimal(p, "lat"), lng = decimal(p, "lng");
    valid(Math.abs(lat) <= 90 && Math.abs(lng) <= 180);
    db.update(
        "update chk_geofence_config set office_name=?,lat=?,lng=? where id=1",
        text(p, "name"),
        lat,
        lng);
  }
}
