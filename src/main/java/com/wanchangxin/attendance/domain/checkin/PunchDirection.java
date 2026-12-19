package com.wanchangxin.attendance.domain.checkin;

import java.time.*;

/**
 * 区分签入和签退的时间规则
 */
public enum PunchDirection {
  IN,
  OUT;

  /**
   * 判断本次签退是否需要提前确认
   * @param now 操作时间
   * @param end 下班时间
   */
  public boolean needsConfirmation(LocalDateTime now, LocalDateTime end) {
    return this == OUT && now.isBefore(end);
  }
}
