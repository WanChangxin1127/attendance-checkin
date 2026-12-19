package com.wanchangxin.attendance.application.scheduling;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.scheduling.Shift;
import com.wanchangxin.attendance.domain.shared.*;
import com.wanchangxin.attendance.infrastructure.persistence.ReadCache;
import com.wanchangxin.attendance.infrastructure.persistence.Store;
import java.time.*;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Service
public class CalendarService {
  private final Store db;
  private final Clock clock;
  private final ObjectMapper json;
  private final ReadCache cache;
  private final ApplicationEventPublisher events;

  /**
   * 初始化排班服务
   *
   * @param db 持久化服务
   * @param clock 业务时钟
   * @param json 数据序列化服务
   * @param cache 读取缓存
   * @param events 排班变更事件发布器
   */
  public CalendarService(
      Store db, Clock clock, ObjectMapper json, ReadCache cache, ApplicationEventPublisher events) {
    this.db = db;
    this.clock = clock;
    this.json = json;
    this.cache = cache;
    this.events = events;
  }

  /**
   * 从快照恢复班次
   *
   * @param raw 原始输入
   */
  public Shift parse(String raw) {
    try {
      return json.readValue(raw, Shift.class);
    } catch (Exception e) {
      throw new IllegalArgumentException(e);
    }
  }

  /**
   * 编码持久化数据
   *
   * @param value 待处理数据
   */
  public String encode(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (Exception e) {
      throw new IllegalArgumentException(e);
    }
  }

  private Shift template(long shiftId) {
    var row = db.first("select * from sched_shift_template where id=?", shiftId);
    valid(!row.isEmpty());
    return new Shift(
        text(row, "name"),
        time(row, "start_time"),
        time(row, "end_time"),
        time(row, "break_start"),
        time(row, "break_end"),
        (Integer) row.get("late_grace_min"),
        (Integer) row.get("early_leave_threshold_min"));
  }

  private LocalTime time(Map<String, Object> row, String key) {
    return row.get(key) == null ? null : LocalTime.parse(text(row, key));
  }

  /**
   * 获得指定班次日期的排班快照
   *
   * @param emp 员工标识
   * @param d 班次日期
   */
  public Shift find(long emp, LocalDate d) {
    String key = "schedule:" + emp + ":" + d;
    String cached = cache.get(key);
    if (cached != null) return parse(cached);
    var row =
        db.first(
            "select shift_snapshot from sched_schedule where employee_id=? and work_date=? and"
                + " status='ACTIVE'",
            emp,
            d);
    require(!row.isEmpty(), 404, 4001);
    String snapshot = textSnapshot(row);
    cache.put(key, snapshot);
    return parse(snapshot);
  }

  private String textSnapshot(Map<String, Object> row) {
    return row.get("shift_snapshot").toString();
  }

  /**
   * 解析包含跨夜班次的当前日期
   *
   * @param emp 员工标识
   */
  public LocalDate active(long emp) {
    var d = today(clock);
    var prev =
        db.first(
            "select end_at_utc from sched_schedule where employee_id=? and work_date=? and"
                + " status='ACTIVE'",
            emp,
            d.minusDays(1));
    if (prev.isEmpty()) return d;
    Instant end = instant(prev.get("end_at_utc"));
    Instant now = clock.instant();
    if (!end.isBefore(now)) return d.minusDays(1);
    // 夜班结束后仍可在缺卡窗口内签退。当日另有排班时保留原来的当日优先规则。
    if (end.atZone(ZONE).toLocalDate().equals(d)
        && !db.first(
                """
select s.id from sched_schedule s join org_employee e on e.id=s.employee_id
join disp_attendance_group g on g.id=coalesce(e.attendance_group_id,
  (select id from disp_attendance_group where is_default=1))
left join disp_daily_statistics ds on ds.employee_id=s.employee_id and ds.work_date=s.work_date
where s.employee_id=? and s.work_date=? and s.status='ACTIVE'
and timestampadd(minute,coalesce(cast(json_unquote(json_extract(ds.rule_snapshot,
  '$.missing_punch_window_min')) as signed),g.missing_punch_window_min),s.end_at_utc)>?
and not exists(select 1 from sched_schedule t where t.employee_id=s.employee_id
  and t.work_date=? and t.status='ACTIVE')
""",
                emp,
                d.minusDays(1),
                java.sql.Timestamp.from(now),
                d)
            .isEmpty()) return d.minusDays(1);
    return d;
  }

  /**
   * 保存班次并更新未来排班
   *
   * @param a 当前操作人
   * @param shift 班次信息
   * @param shiftId 模板标识
   */
  @Transactional
  public void save(Actor a, Shift shift, Long shiftId) {
    a.hr();
    var date = today(clock);
    double hours = shift.worked(date, date.atTime(shift.start()), shift.finish(date)) / 60d;
    if (shiftId == null)
      db.update(
          "insert into"
              + " sched_shift_template(name,start_time,end_time,late_grace_min,early_leave_threshold_min,cross_day,work_hours,break_start,break_end)"
              + " values(?,?,?,?,?,?,?,?,?)",
          shift.name(),
          shift.start(),
          shift.end(),
          shift.late(),
          shift.early(),
          shift.end().isBefore(shift.start()),
          hours,
          shift.restStart(),
          shift.restEnd());
    else {
      db.update(
          "update sched_shift_template set"
              + " name=?,start_time=?,end_time=?,late_grace_min=?,early_leave_threshold_min=?,cross_day=?,work_hours=?,break_start=?,break_end=?"
              + " where id=?",
          shift.name(),
          shift.start(),
          shift.end(),
          shift.late(),
          shift.early(),
          shift.end().isBefore(shift.start()),
          hours,
          shift.restStart(),
          shift.restEnd(),
          shiftId);
      for (var row :
          db.rows(
              "select employee_id,work_date from sched_schedule where shift_id=? and work_date>?",
              shiftId,
              date))
        assign(
            a,
            id(row, "employee_id"),
            LocalDate.parse(text(row, "work_date")),
            shiftId,
            shift,
            "TEMPLATE");
    }
  }

  private void assign(Actor a, long emp, LocalDate date, long shiftId, Shift shift, String source) {
    db.update(
        "insert into"
            + " sched_schedule(employee_id,work_date,shift_id,source,shift_snapshot,end_at_utc,audit)"
            + " values(?,?,?,?,?,?,json_array(json_object('by',?,'time',utc_timestamp()))) on"
            + " duplicate key update audit=json_array_append(coalesce(audit,json_array()),'$'"
            + " ,json_object('by',?,'old',shift_id,'time',utc_timestamp())),shift_id=?,source=?,shift_snapshot=?,end_at_utc=?,settled_at=null",
        emp,
        date,
        shiftId,
        source,
        encode(shift),
        utc(shift.finish(date)),
        a.id(),
        a.id(),
        shiftId,
        source,
        encode(shift),
        utc(shift.finish(date)));
    cache.invalidate("schedule:" + emp + ":" + date);
  }

  /**
   * 按员工和日期批量排班
   *
   * @param a 当前操作人
   * @param employees 员工列表
   * @param days 班次日期列表
   * @param shiftId 模板标识
   */
  @Transactional
  public Object batch(Actor a, List<Long> employees, List<LocalDate> days, long shiftId) {
    a.hr();
    valid(
        employees != null
            && days != null
            && !days.isEmpty()
            && !employees.isEmpty()
            && employees.size() <= 500
            && days.size() <= 31);
    Shift s = template(shiftId);
    Set<Long> active = new HashSet<>();
    for (var r : db.rows("select id from org_employee where status='ACTIVE'"))
      active.add(id(r, "id"));
    var failed = new ArrayList<Long>();
    int count = 0;
    for (long emp : new LinkedHashSet<>(employees)) {
      if (!active.contains(emp)) {
        failed.add(emp);
        continue;
      }
      for (var d : new LinkedHashSet<>(days)) {
        assign(a, emp, d, shiftId, s, "BATCH");
        count++;
      }
    }
    return Map.of("count", count, "failed", failed);
  }

  /**
   * 查询权限范围内的月历
   *
   * @param a 当前操作人
   * @param m 月份或参数集合
   */
  public Object calendar(Actor a, YearMonth m) {
    return db.rows(
        "select s.id,s.employee_id employeeId,e.name employee,s.work_date workDate,s.shift_id"
            + " shiftId,s.shift_snapshot snapshot from sched_schedule s join org_employee e on"
            + " e.id=s.employee_id where "
            + a.scope()
            + " and work_date>=? and work_date<? order by work_date,e.id",
        m.atDay(1),
        m.plusMonths(1).atDay(1));
  }

  /** 查询班次模板 */
  public Object templates() {
    return db.rows("select * from sched_shift_template order by id");
  }

  /**
   * 查询本人可申请的指定目标
   *
   * @param a 当前操作人
   * @param date 目标日期
   */
  public Object targets(Actor a, LocalDate date) {
    return db.rows(
        "select x.id,x.to_shift_id toShiftId,t.name from sched_swap_assignment x join"
            + " sched_shift_template t on t.id=x.to_shift_id where employee_id=? and work_date=?"
            + " and revoked_at is null",
        a.id(),
        date);
  }

  /**
   * 指定或撤销可调班次
   *
   * @param a 当前操作人
   * @param p 业务参数
   */
  @Transactional
  public void designate(Actor a, Map<String, Object> p) {
    long emp = id(p, "employeeId"), target = id(p, "toShiftId");
    var date = LocalDate.parse(text(p, "workDate"));
    template(target);
    var row =
        db.first("select department_id from org_employee where id=? and status='ACTIVE'", emp);
    require(!row.isEmpty(), 404, 2001);
    require(
        a.role().global()
            || a.role() == Role.SUPERVISOR && a.departmentId() == id(row, "department_id"),
        403,
        3001);
    if (Boolean.TRUE.equals(p.get("enabled")))
      db.update(
          "insert into sched_swap_assignment(employee_id,work_date,to_shift_id,assigned_by)"
              + " values(?,?,?,?) on duplicate key update assigned_by=?,revoked_at=null",
          emp,
          date,
          target,
          a.id(),
          a.id());
    else
      db.update(
          "update sched_swap_assignment set revoked_at=utc_timestamp() where employee_id=? and"
              + " work_date=? and to_shift_id=?",
          emp,
          date,
          target);
  }

  private void verify(long assignment, long emp, LocalDate d, long target) {
    require(
        !db.first(
                "select id from sched_swap_assignment where id=? and employee_id=? and work_date=?"
                    + " and to_shift_id=? and revoked_at is null for update",
                assignment,
                emp,
                d,
                target)
            .isEmpty(),
        403,
        3004);
  }

  /**
   * 建立待审批申请
   *
   * @param a 当前操作人
   * @param p 业务参数
   */
  @Transactional
  public long apply(Actor a, Map<String, Object> p) {
    long target = id(p, "toShiftId"), assignment = id(p, "assignmentId");
    var d = LocalDate.parse(text(p, "workDate"));
    verify(assignment, a.id(), d, target);
    var row =
        db.first(
            "select shift_id from sched_schedule where employee_id=? and work_date=? for update",
            a.id(),
            d);
    require(!row.isEmpty() && id(row, "shift_id") != target, 409, 3003);
    return db.insert(
        "insert into"
            + " sched_shift_swap_request(employee_id,assignment_id,work_date,from_shift_id,to_shift_id,reason)"
            + " values(?,?,?,?,?,?)",
        a.id(),
        assignment,
        d,
        id(row, "shift_id"),
        target,
        text(p, "reason"));
  }

  /**
   * 查询可见申请
   *
   * @param a 当前操作人
   */
  public Object requests(Actor a) {
    return db.rows(
        "select r.*,e.name employee,t.name target from sched_shift_swap_request r join org_employee"
            + " e on r.employee_id=e.id join sched_shift_template t on t.id=r.to_shift_id where "
            + a.scope()
            + " order by r.id desc");
  }

  /**
   * 校验审批范围并处理申请
   *
   * @param a 当前操作人
   * @param request 请求或申请标识
   * @param approved 审批结果
   */
  @Transactional
  public void approve(Actor a, long request, boolean approved) {
    var row =
        db.first(
            "select r.*,e.department_id from sched_shift_swap_request r join org_employee e on"
                + " r.employee_id=e.id where r.id=? and r.status='PENDING' for update",
            request);
    require(!row.isEmpty(), 409, 3003);
    a.approve(id(row, "department_id"));
    long emp = id(row, "employee_id"), target = id(row, "to_shift_id");
    var d = LocalDate.parse(text(row, "work_date"));
    if (approved) {
      verify(id(row, "assignment_id"), emp, d, target);
      require(
          !db.first(
                  "select id from sched_schedule where employee_id=? and work_date=? and shift_id=?"
                      + " for update",
                  emp,
                  d,
                  id(row, "from_shift_id"))
              .isEmpty(),
          409,
          3003);
      assign(a, emp, d, target, template(target), "SWAP");
      events.publishEvent(new ScheduleChanged(emp, d));
    }
    db.update(
        "update sched_shift_swap_request set approver_id=?,status=? where id=?",
        a.id(),
        approved ? "APPROVED" : "REJECTED",
        request);
  }
}
