package com.wanchangxin.attendance.application.reporting;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.alibaba.excel.EasyExcel;
import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import com.wanchangxin.attendance.infrastructure.persistence.Store;
import java.io.OutputStream;
import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@Service
public class Reports {
  private final Store db;
  private final TransactionTemplate tx;
  private final Clock clock;

  /**
   * 初始化报表服务
   * @param db 持久化服务
   * @param tx 事务模板
   * @param clock 业务时钟
   */
  public Reports(Store db, TransactionTemplate tx, Clock clock) {
    this.db = db;
    this.tx = tx;
    this.clock = clock;
  }

  @Scheduled(cron = "${app.report.month-cron}", zone = "${app.timezone}")
  void closeMonth() {
    refresh(YearMonth.from(today(clock)).minusMonths(1));
  }

  private long refresh(YearMonth month) {
    try {
      return Objects.requireNonNull(
          tx.execute(
              status -> {
                String m = month.toString();
                db.update(
                    "insert ignore into"
                        + " rep_monthly_report(month,department_id,status,need_recompute)"
                        + " values(?,0,'GENERATING',1)",
                    m);
                var r =
                    db.first(
                        "select *,cast(need_recompute as unsigned) dirty from rep_monthly_report"
                            + " where month=? and department_id=0 for update",
                        m);
                long id = id(r, "id");
                if (num(r, "dirty") == 0 && "READY".equals(r.get("status"))) return id;
                db.update("delete from rep_report_detail where report_id=?", id);
                db.update(
                    """
insert into rep_report_detail(report_id,employee_id,work_days,work_minutes,late_times,early_times,missing_times,absent_days,exception_count)
select ?,d.employee_id,sum(d.work_days),sum(d.work_minutes),sum(coalesce(x.late,0)),sum(coalesce(x.early,0)),
sum(coalesce(x.missing,0)),sum(coalesce(x.absent,0)),sum(coalesce(x.total,0))
from disp_daily_statistics d left join (
select employee_id,work_date,sum(type='LATE') late,sum(type='EARLY_LEAVE') early,sum(type='MISSING_PUNCH') missing,
sum(type='ABSENTEEISM') absent,count(*) total from disp_attendance_exception where handled=0 and work_date>=? and work_date<?
group by employee_id,work_date) x on d.employee_id=x.employee_id and d.work_date=x.work_date
where d.work_date>=? and d.work_date<? group by d.employee_id
""",
                    id,
                    month.atDay(1),
                    month.plusMonths(1).atDay(1),
                    month.atDay(1),
                    month.plusMonths(1).atDay(1));
                require(
                    db.update(
                            "update rep_monthly_report set"
                                + " generated_at=utc_timestamp(),status='READY',need_recompute=0"
                                + " where id=? and revision=?",
                            id,
                            r.get("revision"))
                        == 1,
                    503,
                    6007);
                return id;
              }));
    } catch (Exception e) {
      LoggerFactory.getLogger(getClass())
          .error("Monthly refresh failed month={} cause={}", month, e.getClass().getSimpleName());
      throw new Problem(503, 6007, Map.of());
    }
  }

  private List<Map<String, Object>> page(Actor a, long report, Long dept, long cursor, int count) {
    if (dept != null && !a.role().global())
      require(a.role() == Role.SUPERVISOR && dept == a.departmentId(), 403, 6001);
    return db.rows(
        "select e.id,e.emp_no empNo,e.name,d.name department,r.work_days workDays,r.work_minutes"
            + " workMinutes,r.late_times lateTimes,r.early_times earlyTimes,r.missing_times"
            + " missingTimes,r.absent_days absentDays,r.exception_count exceptionCount from"
            + " rep_report_detail r join org_employee e on r.employee_id=e.id join org_department d"
            + " on e.department_id=d.id where r.report_id=? and "
            + a.scope()
            + " and (? is null or d.id=?) and e.id>? order by e.id limit ?",
        report,
        dept,
        dept,
        cursor,
        count);
  }

  /**
   * 生成并查询可见月报
   * @param a 当前操作人
   * @param month 统计月份
   * @param dept 部门范围
   */
  public Object monthly(Actor a, YearMonth month, Long dept) {
    long report = refresh(month);
    var result =
        db.first(
            "select generated_at generatedAt,need_recompute needRecompute,status from"
                + " rep_monthly_report where id=?",
            report);
    result.put("rows", page(a, report, dept, 0, Integer.MAX_VALUE));
    return result;
  }

  /**
   * 导出前校验权限和刷新快照
   * @param a 当前操作人
   * @param month 统计月份
   */
  public long prepare(Actor a, YearMonth month) {
    require(a.role().global(), 403, 6001);
    return refresh(month);
  }

  /**
   * 按页读取月报并流式写出工作簿
   * @param a 当前操作人
   * @param report 快照标识
   * @param dept 部门范围
   * @param stream 文件输出流
   */
  @Transactional(readOnly = true)
  public void export(Actor a, long report, Long dept, OutputStream stream) {
    require(a.role().global(), 403, 6001);
    var head =
        List.of("工号", "姓名", "部门", "出勤天数", "工时（分钟）", "迟到次数", "早退次数", "缺卡次数", "旷工天数", "异常总数").stream()
            .map(List::of)
            .toList();
    var keys =
        List.of(
            "empNo",
            "name",
            "department",
            "workDays",
            "workMinutes",
            "lateTimes",
            "earlyTimes",
            "missingTimes",
            "absentDays",
            "exceptionCount");
    try (var writer = EasyExcel.write(stream).autoCloseStream(false).head(head).build()) {
      var sheet = EasyExcel.writerSheet("月度考勤").build();
      long cursor = 0;
      while (true) {
        var rows = page(a, report, dept, cursor, 500);
        writer.write(
            rows.stream().map(row -> keys.stream().map(row::get).toList()).toList(), sheet);
        if (rows.size() < 500) break;
        cursor = id(rows.getLast(), "id");
      }
    } catch (RuntimeException ex) {
      LoggerFactory.getLogger(getClass()).error("Report export failed report={}", report, ex);
      throw new Problem(500, 6002, Map.of());
    }
  }
}
