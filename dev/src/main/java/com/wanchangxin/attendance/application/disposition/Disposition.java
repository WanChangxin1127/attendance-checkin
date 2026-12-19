package com.wanchangxin.attendance.application.disposition;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.checkin.PunchSaved;
import com.wanchangxin.attendance.application.organization.Directory;
import com.wanchangxin.attendance.application.scheduling.CalendarService;
import com.wanchangxin.attendance.application.scheduling.ScheduleChanged;
import com.wanchangxin.attendance.domain.shared.*;
import com.wanchangxin.attendance.infrastructure.acl.Verification;
import com.wanchangxin.attendance.infrastructure.persistence.Store;
import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@Service
public class Disposition {
  private final Store db;
  private final Clock clock;
  private final Directory org;
  private final CalendarService schedules;
  private final Verification ai;
  private final TransactionTemplate tx;

  /**
   * 初始化异常处置服务
   *
   * @param db 持久化服务
   * @param clock 业务时钟
   * @param org 组织服务
   * @param schedules 排班服务
   * @param ai 智能服务适配器
   * @param source 事务配置
   */
  public Disposition(
      Store db,
      Clock clock,
      Directory org,
      CalendarService schedules,
      Verification ai,
      TransactionTemplate source) {
    this.db = db;
    this.clock = clock;
    this.org = org;
    this.schedules = schedules;
    this.ai = ai;
    tx = new TransactionTemplate(Objects.requireNonNull(source.getTransactionManager()));
    tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @TransactionalEventListener
  void punched(PunchSaved event) {
    refresh(event.employeeId(), event.workDate());
  }

  @TransactionalEventListener
  void rescheduled(ScheduleChanged event) {
    if (!event.workDate().isAfter(today(clock))) refresh(event.employeeId(), event.workDate());
  }

  private void refresh(long emp, LocalDate date) {
    try {
      tx.executeWithoutResult(t -> calculate(emp, date));
    } catch (RuntimeException ex) {
      LoggerFactory.getLogger(getClass())
          .error(
              "Daily calculation failed employee={} date={} cause={}",
              emp,
              date,
              ex.getClass().getSimpleName());
    }
  }

  @Scheduled(cron = "${app.scan.cron}", zone = "${app.timezone}")
  void scan() {
    for (var row :
        db.rows(
            "select employee_id,work_date from sched_schedule where work_date=? and"
                + " status='ACTIVE'",
            today(clock))) refresh(id(row, "employee_id"), LocalDate.parse(text(row, "work_date")));
  }

  @Scheduled(cron = "${app.scan.due-cron}", zone = "${app.timezone}")
  void due() {
    for (var row :
        db.rows(
            "select s.employee_id,s.work_date from sched_schedule s join org_employee e on"
                + " e.id=s.employee_id join disp_attendance_group g on"
                + " g.id=coalesce(e.attendance_group_id,(select id from disp_attendance_group where"
                + " is_default=1)) left join disp_daily_statistics ds on"
                + " ds.employee_id=s.employee_id and ds.work_date=s.work_date where"
                + " s.status='ACTIVE' and s.settled_at is null and"
                + " timestampadd(minute,coalesce(cast(json_unquote(json_extract(ds.rule_snapshot,'$.missing_punch_window_min'))"
                + " as signed),g.missing_punch_window_min),s.end_at_utc)<=? order by s.end_at_utc"
                + " limit 1000",
            java.sql.Timestamp.from(clock.instant())))
      refresh(id(row, "employee_id"), LocalDate.parse(text(row, "work_date")));
  }

  private void issue(
      long emp, LocalDate date, String type, String detail, String dir, String snapshot) {
    int n =
        db.update(
            "insert ignore into"
                + " disp_attendance_exception(employee_id,work_date,type,detail,missing_direction,rule_snapshot)"
                + " values(?,?,?,?,?,?)",
            emp,
            date,
            type,
            detail,
            dir,
            snapshot);
    if (n > 0) {
      var r =
          db.first(
              "select id from disp_attendance_exception where employee_id=? and work_date=? and"
                  + " type=?",
              emp,
              date,
              type);
      db.update(
          "insert ignore into disp_site_message(employee_id,exception_id,body,created_at)"
              + " values(?,?,?,utc_timestamp())",
          emp,
          r.get("id"),
          date + " · " + ai.reminder(type, detail));
    } else
      db.update(
          "update disp_attendance_exception set"
              + " detail=?,missing_direction=?,handled=0,handle_type='NONE' where employee_id=? and"
              + " work_date=? and type=? and handle_type<>'WAIVED'",
          detail,
          dir,
          emp,
          date,
          type);
  }

  private void calculate(long emp, LocalDate day) {
    var locked =
        db.first(
            "select id from sched_schedule where employee_id=? and work_date=? and status='ACTIVE'"
                + " for update",
            emp,
            day);
    if (locked.isEmpty()) return;
    var s = schedules.find(emp, day);
    var old =
        db.first(
            "select rule_snapshot from disp_daily_statistics where employee_id=? and work_date=?",
            emp,
            day);
    JsonNode rules;
    try {
      rules =
          old.isEmpty()
              ? new ObjectMapper().valueToTree(org.rules(emp))
              : new ObjectMapper().readTree(old.get("rule_snapshot").toString());
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
    String snapshot = rules.toString();
    int late = s.late() == null ? rules.path("late_grace_min").asInt() : s.late();
    int early = s.early() == null ? rules.path("early_leave_threshold_min").asInt() : s.early();
    boolean expired =
        !clock
            .instant()
            .isBefore(
                s.finish(day)
                    .plusMinutes(rules.path("missing_punch_window_min").asInt())
                    .atZone(ZONE)
                    .toInstant());
    Map<String, LocalDateTime> punches = new HashMap<>();
    for (var r :
        db.rows(
            "select direction,check_time from chk_attendance_record where employee_id=? and"
                + " work_date=? and valid_direction is not null and is_demo=0",
            emp,
            day)) punches.put(text(r, "direction"), local(r.get("check_time")));
    for (var r :
        db.rows(
            "select direction,target_time from disp_makeup_request where employee_id=? and"
                + " work_date=? and status='APPROVED' order by id",
            emp,
            day)) punches.put(text(r, "direction"), local(r.get("target_time")));
    var in = punches.get("IN");
    var out = punches.get("OUT");
    var active = new HashSet<String>();
    if (in != null && in.isAfter(day.atTime(s.start()).plusMinutes(late))) {
      active.add("LATE");
      issue(
          emp,
          day,
          "LATE",
          "迟到 " + Duration.between(day.atTime(s.start()), in).toMinutes() + " 分钟",
          null,
          snapshot);
    }
    if (out != null && out.isBefore(s.finish(day).minusMinutes(early))) {
      active.add("EARLY_LEAVE");
      issue(
          emp,
          day,
          "EARLY_LEAVE",
          "早退 " + Duration.between(out, s.finish(day)).toMinutes() + " 分钟",
          null,
          snapshot);
    }
    if (expired && punches.isEmpty()) {
      active.add("ABSENTEEISM");
      issue(emp, day, "ABSENTEEISM", "旷工", null, snapshot);
    }
    if (expired && punches.size() == 1) {
      active.add("MISSING_PUNCH");
      issue(
          emp,
          day,
          "MISSING_PUNCH",
          in == null ? "缺上班卡" : "缺下班卡",
          in == null ? "IN" : "OUT",
          snapshot);
    }
    for (var r :
        db.rows(
            "select id,type from disp_attendance_exception where employee_id=? and work_date=? and"
                + " handled=0",
            emp,
            day)) {
      if (!active.contains(text(r, "type")))
        db.update(
            "update disp_attendance_exception set handled=1,handle_type='RECOMPUTED' where id=?",
            r.get("id"));
    }
    int minutes = s.worked(day, in, out);
    int days = punches.isEmpty() ? 0 : 1;
    db.update(
        "insert into"
            + " disp_daily_statistics(employee_id,work_date,result,work_minutes,work_days,rule_snapshot)"
            + " values(?,?,?,?,?,?) on duplicate key update"
            + " result=?,work_minutes=?,work_days=?,revision=revision+1",
        emp,
        day,
        active.isEmpty() ? "NORMAL" : "ABNORMAL",
        minutes,
        days,
        snapshot,
        active.isEmpty() ? "NORMAL" : "ABNORMAL",
        minutes,
        days);
    if (expired)
      db.update(
          "update sched_schedule set settled_at=utc_timestamp() where id=?", locked.get("id"));
    dirty(day);
  }

  private void dirty(LocalDate day) {
    db.update(
        "update rep_monthly_report set need_recompute=1,revision=revision+1 where month=?",
        YearMonth.from(day).toString());
  }

  /**
   * 按当前权限查询异常
   *
   * @param a 当前操作人
   * @param m 月份或参数集合
   * @param dept 部门范围
   * @param type 业务类型
   */
  public Object exceptions(Actor a, YearMonth m, Long dept, String type) {
    if (dept != null && !a.role().global())
      require(a.role().approves() && dept == a.departmentId(), 403, 5001);
    return db.rows(
        "select x.*,e.name employee,(select max(q.status) from disp_makeup_request q where"
            + " q.exception_id=x.id and q.status='PENDING') pending from disp_attendance_exception"
            + " x join org_employee e on e.id=x.employee_id where "
            + a.scope()
            + " and x.work_date>=? and x.work_date<? and (? is null or e.department_id=?) and (? is"
            + " null or x.type=?) order by x.work_date desc,x.id desc",
        m.atDay(1),
        m.plusMonths(1).atDay(1),
        dept,
        dept,
        type,
        type);
  }

  /**
   * 建立待审批申请
   *
   * @param a 当前操作人
   * @param p 业务参数
   */
  @Transactional
  public long apply(Actor a, Map<String, Object> p) {
    var day = LocalDate.parse(text(p, "workDate"));
    var r =
        db.first(
            "select * from disp_attendance_exception where employee_id=? and work_date=? and"
                + " handled=0 and (? is null or id=?) order by id limit 1 for update",
            a.id(),
            day,
            p.get("exceptionId"),
            p.get("exceptionId"));
    require(!r.isEmpty(), 404, 5001);
    require(
        db.first(
                "select id from disp_makeup_request where exception_id=? and status='PENDING'",
                r.get("id"))
            .isEmpty(),
        409,
        5002);
    String dir =
        switch (text(r, "type")) {
          case "LATE" -> "IN";
          case "EARLY_LEAVE" -> "OUT";
          default ->
              Objects.toString(
                  r.get("missing_direction"), Objects.toString(p.get("direction"), "IN"));
        };
    valid(Set.of("IN", "OUT").contains(dir));
    String raw = text(p, "targetTime");
    var s = schedules.find(a.id(), day);
    LocalDateTime time =
        raw.contains("T") ? LocalDateTime.parse(raw) : day.atTime(LocalTime.parse(raw));
    if (!raw.contains("T") && s.end().isBefore(s.start()) && time.toLocalTime().isBefore(s.start()))
      time = time.plusDays(1);
    valid(time.toLocalDate().equals(day) || time.toLocalDate().equals(s.finish(day).toLocalDate()));
    return db.insert(
        "insert into"
            + " disp_makeup_request(employee_id,work_date,exception_id,direction,target_time,reason)"
            + " values(?,?,?,?,?,?)",
        a.id(),
        day,
        r.get("id"),
        dir,
        utc(time),
        text(p, "reason"));
  }

  /**
   * 查询可见申请
   *
   * @param a 当前操作人
   */
  public Object requests(Actor a) {
    return db.rows(
        "select q.*,e.name employee from disp_makeup_request q join org_employee e on"
            + " e.id=q.employee_id where "
            + a.scope()
            + " order by q.id desc");
  }

  /**
   * 校验审批范围并处理申请
   *
   * @param a 当前操作人
   * @param key 目标标识
   * @param ok 判断结果
   * @param comment 审批意见
   */
  @Transactional
  public void approve(Actor a, long key, boolean ok, String comment) {
    var r =
        db.first(
            "select q.*,e.department_id from disp_makeup_request q join org_employee e on"
                + " q.employee_id=e.id where q.id=? and q.status='PENDING' for update",
            key);
    require(!r.isEmpty(), 409, 5006);
    a.approve(id(r, "department_id"));
    db.update(
        "update disp_makeup_request set approver_id=?,status=?,comment=? where id=?",
        a.id(),
        ok ? "APPROVED" : "REJECTED",
        comment,
        key);
    if (ok) {
      require(
          db.update(
                  "update disp_attendance_exception set"
                      + " handled=1,handle_type='MAKEUP_APPROVED',handled_by=? where id=? and"
                      + " handled=0",
                  a.id(),
                  r.get("exception_id"))
              == 1,
          409,
          5006);
      calculate(id(r, "employee_id"), LocalDate.parse(text(r, "work_date")));
    }
  }

  /**
   * 豁免未处理异常并标记月报刷新
   *
   * @param a 当前操作人
   * @param key 目标标识
   */
  @Transactional
  public void waive(Actor a, long key) {
    a.hr();
    var r =
        db.first(
            "select work_date from disp_attendance_exception where id=? and handled=0 for update",
            key);
    require(!r.isEmpty(), 409, 5006);
    require(
        db.first(
                "select id from disp_makeup_request where exception_id=? and status='PENDING'", key)
            .isEmpty(),
        409,
        5002);
    db.update(
        "update disp_attendance_exception set handled=1,handle_type='WAIVED',handled_by=? where"
            + " id=?",
        a.id(),
        key);
    dirty(LocalDate.parse(text(r, "work_date")));
  }

  /**
   * 分页查询本人站内消息
   *
   * @param a 当前操作人
   * @param page 页码
   * @param size 每页条数
   */
  public Object inbox(Actor a, int page, int size) {
    valid(page > 0 && size > 0 && size <= 100);
    return db.rows(
        "select id,body,created_at createdAt,read_at readAt from disp_site_message where"
            + " employee_id=? order by id desc limit ? offset ?",
        a.id(),
        size,
        (page - 1) * size);
  }

  /**
   * 将本人消息标记已读
   *
   * @param a 当前操作人
   * @param key 目标标识
   */
  public void read(Actor a, long key) {
    require(
        db.update(
                "update disp_site_message set read_at=coalesce(read_at,utc_timestamp()) where"
                    + " employee_id=? and id=?",
                a.id(),
                key)
            > 0,
        403,
        5001);
  }
}
