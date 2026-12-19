package com.wanchangxin.attendance.domain.shared;

import java.time.*;
import java.util.*;

/**
 * 统一输入校验和时间换算
 */
public final class Check {
  /**
   * 北京时间对应的业务时区
   */
  public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  private Check() {}

  /**
   * 检查业务约束
   * @param ok 判断结果
   * @param status 响应状态
   * @param code 异常码
   */
  public static void require(boolean ok, int status, int code) {
    if (!ok) throw new Problem(status, code, Map.of());
  }

  /**
   * 检查输入是否有效
   * @param ok 判断结果
   */
  public static void valid(boolean ok) {
    require(ok, 400, 9001);
  }

  /**
   * 提取非空文本
   * @param values 请求字段
   * @param key 目标标识
   */
  public static String text(Map<String, ?> values, String key) {
    String s = Objects.toString(values.get(key), "").trim();
    valid(!s.isBlank() && s.length() <= 255);
    return s;
  }

  /**
   * 读取正整数标识
   * @param values 请求字段
   * @param key 目标标识
   */
  public static long id(Map<String, ?> values, String key) {
    long n = Long.parseLong(text(values, key));
    valid(n > 0);
    return n;
  }

  /**
   * 读取整数参数
   * @param values 请求字段
   * @param key 目标标识
   */
  public static int num(Map<String, ?> values, String key) {
    return Integer.parseInt(text(values, key));
  }

  /**
   * 读取有限小数
   * @param m 月份或参数集合
   * @param k 参数名
   */
  public static double decimal(Map<String, ?> m, String k) {
    double v = Double.parseDouble(text(m, k));
    valid(Double.isFinite(v));
    return v;
  }

  /**
   * 将数据库时间统一为绝对时刻
   * @param time 待转换时间
   */
  public static Instant instant(Object time) {
    if (time instanceof Instant value) return value;
    if (time instanceof LocalDateTime local) return local.toInstant(ZoneOffset.UTC);
    return ((java.sql.Timestamp) time).toInstant();
  }

  /**
   * 取得当前北京日期
   * @param clock 业务时钟
   */
  public static LocalDate today(Clock clock) {
    return LocalDate.now(clock.withZone(ZONE));
  }

  /**
   * 转换为北京时间
   * @param time 待转换时间
   */
  public static LocalDateTime local(Object time) {
    return instant(time).atZone(ZONE).toLocalDateTime();
  }

  /**
   * 转换为数据库时间戳
   * @param time 待转换时间
   */
  public static java.sql.Timestamp utc(LocalDateTime time) {
    return java.sql.Timestamp.from(time.atZone(ZONE).toInstant());
  }
}
