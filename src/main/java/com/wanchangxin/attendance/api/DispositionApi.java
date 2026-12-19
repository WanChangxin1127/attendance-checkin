package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.disposition.Disposition;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class DispositionApi {
  private final Disposition service;

  DispositionApi(Disposition service) {
    this.service = service;
  }

  @GetMapping("/attendance/exceptions")
  Object exceptions(
      @RequestAttribute Actor actor,
      @RequestParam String month,
      @RequestParam(required = false) Long deptId,
      @RequestParam(required = false) String type) {
    return service.exceptions(actor, YearMonth.parse(month), deptId, type);
  }

  @PutMapping("/attendance/exceptions/{id}/waive")
  void waive(@RequestAttribute Actor actor, @PathVariable long id) {
    service.waive(actor, id);
  }

  @GetMapping("/makeup")
  Object list(@RequestAttribute Actor actor) {
    return service.requests(actor);
  }

  @PostMapping("/makeup")
  Object apply(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    return Map.of("id", service.apply(actor, p));
  }

  @PostMapping("/makeup/{id}/approve")
  void approve(
      @RequestAttribute Actor actor, @PathVariable long id, @RequestBody Map<String, Object> p) {
    valid(p.get("approved") instanceof Boolean);
    service.approve(
        actor, id, Boolean.TRUE.equals(p.get("approved")), Objects.toString(p.get("comment"), ""));
  }

  @GetMapping("/messages")
  Object inbox(
      @RequestAttribute Actor actor,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "50") int size) {
    return service.inbox(actor, page, size);
  }

  @PutMapping("/messages/{id}/read")
  void read(@RequestAttribute Actor actor, @PathVariable long id) {
    service.read(actor, id);
  }
}
