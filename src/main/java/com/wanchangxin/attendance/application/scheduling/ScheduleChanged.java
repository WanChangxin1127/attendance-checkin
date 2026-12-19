package com.wanchangxin.attendance.application.scheduling;

import java.time.LocalDate;

/**
 * 调班获批后通知判定服务更新已有统计。
 *
 * @param employeeId 员工标识
 * @param workDate 班次日期
 */
public record ScheduleChanged(long employeeId, LocalDate workDate) {}
