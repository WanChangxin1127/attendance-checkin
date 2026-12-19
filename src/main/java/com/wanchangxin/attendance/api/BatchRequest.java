package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

record BatchRequest(List<Long> employeeIds, List<LocalDate> workDates, long shiftId) {}
