package com.wanchangxin.attendance.infrastructure.persistence;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;

/**
 * 仅对读视图使用短期缓存，业务校验始终使用事务里的最新值
 */
@Component
public class ReadCache {
  private final StringRedisTemplate redis;

  /**
   * 初始化视图缓存
   * @param redis 缓存连接
   */
  public ReadCache(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /**
   * 读取短期缓存
   * @param key 目标标识
   */
  public String get(String key) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) return null;
    try {
      return redis.opsForValue().get("week01:" + key);
    } catch (DataAccessException e) {
      return null;
    }
  }

  /**
   * 缓存已提交的业务视图
   * @param key 目标标识
   * @param value 待处理数据
   */
  public void put(String key, String value) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) return;
    try {
      redis.opsForValue().set("week01:" + key, value, Duration.ofSeconds(30));
    } catch (DataAccessException ignored) {
    }
  }

  /**
   * 事务成功后删除指定缓存
   * @param key 目标标识
   */
  public void invalidate(String key) {
    Runnable remove =
        () -> {
          try {
            redis.delete("week01:" + key);
          } catch (DataAccessException ignored) {
          }
        };
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      remove.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          /**
           * 清理已提交数据对应的缓存
           */
          @Override
          public void afterCommit() {
            remove.run();
          }
        });
  }
}
