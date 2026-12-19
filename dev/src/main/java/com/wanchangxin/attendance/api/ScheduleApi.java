package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.scheduling.CalendarService;
import com.wanchangxin.attendance.domain.scheduling.Shift;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/schedule")
class ScheduleApi {
  private final CalendarService service;

  ScheduleApi(CalendarService service) {
    this.service = service;
  }

  @GetMapping("/calendar")
  Object list(@RequestAttribute Actor actor, @RequestParam String month) {
    return service.calendar(actor, YearMonth.parse(month));
  }

  @GetMapping("/templates")
  Object templates() {
    return service.templates();
  }

  @PostMapping("/templates")
  void save(
      @RequestAttribute Actor actor,
      @RequestParam(required = false) Long id,
      @RequestBody Shift shift) {
    service.save(actor, shift, id);
  }

  @PostMapping("/batch")
  Object batch(@RequestAttribute Actor actor, @RequestBody BatchRequest body) {
    return service.batch(actor, body.employeeIds(), body.workDates(), body.shiftId());
  }

  @GetMapping("/swap-assignments")
  Object targets(@RequestAttribute Actor actor, @RequestParam LocalDate workDate) {
    return service.targets(actor, workDate);
  }

  @PutMapping("/swap-assignments")
  void assign(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    service.designate(actor, p);
  }

  @GetMapping("/swap")
  Object swaps(@RequestAttribute Actor actor) {
    return service.requests(actor);
  }

  @PostMapping("/swap")
  Object apply(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    return Map.of("id", service.apply(actor, p));
  }

  @PostMapping("/swap/{id}/approve")
  void approve(
      @RequestAttribute Actor actor, @PathVariable long id, @RequestBody Map<String, Boolean> p) {
    valid(p.get("approved") != null);
    service.approve(actor, id, p.get("approved"));
  }
}
