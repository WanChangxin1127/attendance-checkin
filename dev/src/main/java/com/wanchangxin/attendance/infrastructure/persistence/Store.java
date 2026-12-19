package com.wanchangxin.attendance.infrastructure.persistence;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import java.sql.Statement;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

/**
 * 封装参数绑定与数据行读取
 */
@Repository
public class Store {
  private final JdbcTemplate sql;

  /**
   * 初始化持久化服务
   * @param sql 数据库连接模板
   */
  public Store(JdbcTemplate sql) {
    this.sql = sql;
  }

  /**
   * 读取参数化查询的结果行
   * @param query 参数化语句
   * @param args 绑定参数
   */
  public List<Map<String, Object>> rows(String query, Object... args) {
    var rows = sql.queryForList(query, args);
    for (var row : rows)
      row.replaceAll(
          (key, value) ->
              value instanceof LocalDateTime t
                  ? t.toInstant(ZoneOffset.UTC)
                  : value instanceof java.sql.Timestamp stamp ? stamp.toInstant() : value);
    return rows;
  }

  /**
   * 读取首行或返回空集合
   * @param query 参数化语句
   * @param args 绑定参数
   */
  public Map<String, Object> first(String query, Object... args) {
    var l = rows(query, args);
    return l.isEmpty() ? new LinkedHashMap<>() : l.getFirst();
  }

  /**
   * 执行参数化写入
   * @param query 参数化语句
   * @param args 绑定参数
   */
  public int update(String query, Object... args) {
    return sql.update(query, args);
  }

  /**
   * 新增记录并取得主键
   * @param query 参数化语句
   * @param args 绑定参数
   */
  public long insert(String query, Object... args) {
    var key = new GeneratedKeyHolder();
    sql.update(
        c -> {
          var ps = c.prepareStatement(query, Statement.RETURN_GENERATED_KEYS);
          for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
          return ps;
        },
        key);
    return Objects.requireNonNull(key.getKey()).longValue();
  }
}
