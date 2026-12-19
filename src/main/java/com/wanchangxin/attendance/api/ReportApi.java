package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.reporting.Reports;
import com.wanchangxin.attendance.domain.shared.*;
import jakarta.servlet.http.HttpServletResponse;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/report/monthly")
class ReportApi {
  private final Reports service;

  ReportApi(Reports service) {
    this.service = service;
  }

  @GetMapping
  Object query(
      @RequestAttribute Actor actor,
      @RequestParam String month,
      @RequestParam(required = false) Long deptId) {
    return service.monthly(actor, YearMonth.parse(month), deptId);
  }

  @GetMapping("/export")
  void export(
      @RequestAttribute Actor actor,
      @RequestParam String month,
      @RequestParam(required = false) Long deptId,
      HttpServletResponse response)
      throws java.io.IOException {
    long report = service.prepare(actor, YearMonth.parse(month));
    response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    response.setHeader("Content-Disposition", "attachment; filename=attendance-" + month + ".xlsx");
    service.export(actor, report, deptId, response.getOutputStream());
  }
}
