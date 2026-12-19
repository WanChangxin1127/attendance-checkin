package com.wanchangxin.attendance.application.checkin;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

/**
 * 打卡事务提交后触发当日统计
 * @param employeeId 员工标识
 * @param workDate 班次日期
 */
public record PunchSaved(long employeeId, LocalDate workDate) {}
