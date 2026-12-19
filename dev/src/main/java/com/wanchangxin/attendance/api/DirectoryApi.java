package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.organization.Directory;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class DirectoryApi {
  private final Directory service;

  DirectoryApi(Directory service) {
    this.service = service;
  }

  @GetMapping("/employees")
  Object employees(@RequestAttribute Actor actor) {
    return service.employees(actor);
  }

  @PostMapping("/employees")
  void employee(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    service.employee(actor, p);
  }

  @GetMapping("/departments")
  Object departments(@RequestAttribute Actor actor) {
    return service.departments(actor);
  }

  @PostMapping("/departments")
  void department(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    service.department(actor, p);
  }

  @GetMapping("/users")
  Object users(@RequestAttribute Actor actor) {
    return service.users(actor);
  }

  @PostMapping("/users")
  void user(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    service.user(actor, p);
  }

  @GetMapping("/employees/me/face-consent")
  Object profile(@RequestAttribute Actor actor) {
    return service.profile(actor);
  }

  @PutMapping("/employees/me/face-consent")
  Object consent(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    valid(p.get("granted") instanceof Boolean && !p.containsKey("employeeId"));
    return service.consent(actor, num(p, "photoVersion"), Boolean.TRUE.equals(p.get("granted")));
  }

  @PutMapping("/employees/{id}/photo")
  void photo(
      @RequestAttribute Actor actor, @PathVariable long id, @RequestBody Map<String, Object> p) {
    service.photo(actor, id, text(p, "photoRef"));
  }

  @GetMapping("/settings/attendance-groups")
  Object groups(@RequestAttribute Actor actor) {
    return service.groups(actor);
  }

  @PostMapping("/settings/attendance-groups")
  void create(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    service.group(actor, null, p);
  }

  @PutMapping("/settings/attendance-groups/{id}")
  void update(
      @RequestAttribute Actor actor, @PathVariable long id, @RequestBody Map<String, Object> p) {
    service.group(actor, id, p);
  }

  @PutMapping("/employees/{id}/attendance-group")
  void assign(
      @RequestAttribute Actor actor, @PathVariable long id, @RequestBody Map<String, Object> p) {
    service.changeGroup(actor, id, p.get("groupId") == null ? null : id(p, "groupId"));
  }

  @GetMapping("/settings/fence")
  Object fence() {
    return service.fence();
  }

  @PutMapping("/settings/fence")
  void setFence(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    service.fence(actor, p);
  }
}
