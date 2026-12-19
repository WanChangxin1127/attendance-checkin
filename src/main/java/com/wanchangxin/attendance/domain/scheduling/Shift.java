package com.wanchangxin.attendance.domain.scheduling;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import java.time.*;

/**
 * 按班次日期展开夜班和休息区间
 * @param name 模板名称
 * @param start 上班时间
 * @param end 下班时间
 * @param restStart 休息起点
 * @param restEnd 休息终点
 * @param late 迟到宽限分钟
 * @param early 早退阈值分钟
 */
public record Shift(
    String name,
    LocalTime start,
    LocalTime end,
    LocalTime restStart,
    LocalTime restEnd,
    Integer late,
    Integer early) {
  /**
   * 校验班次跨度和休息区间
   */
  public Shift {
    valid(name != null && !name.isBlank() && start != null && end != null && !start.equals(end));
    valid((restStart == null) == (restEnd == null));
    valid((late == null || late >= 0) && (early == null || early >= 0));
    if (restStart != null)
      valid(
          offset(start, restStart) < offset(start, restEnd)
              && offset(start, restEnd) <= offset(start, end));
  }

  private static int offset(LocalTime start, LocalTime t) {
    return Math.floorMod(t.toSecondOfDay() - start.toSecondOfDay(), 86400);
  }

  /**
   * 将班次内时刻展开至实际日期
   * @param d 班次日期
   * @param t 班次内时刻
   */
  public LocalDateTime at(LocalDate d, LocalTime t) {
    return d.atTime(start).plusSeconds(offset(start, t));
  }

  /**
   * 取得班次结束日期和时间
   * @param d 班次日期
   */
  public LocalDateTime finish(LocalDate d) {
    return at(d, end);
  }

  /**
   * 计算扣除重叠休息后的有效分钟
   * @param d 班次日期
   * @param in 实到时间
   * @param out 实退时间
   */
  public int worked(LocalDate d, LocalDateTime in, LocalDateTime out) {
    if (in == null || out == null || !out.isAfter(in)) return 0;
    long seconds = Duration.between(in, out).getSeconds();
    if (restStart != null) {
      var a = at(d, restStart);
      var b = at(d, restEnd);
      seconds -=
          Math.max(
              0, Duration.between(in.isAfter(a) ? in : a, out.isBefore(b) ? out : b).getSeconds());
    }
    return (int) (seconds / 60);
  }
}
