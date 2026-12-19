package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.checkin.Punches;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/attendance")
class PunchApi {
  private final Punches punches;

  PunchApi(Punches punches) {
    this.punches = punches;
  }

  @GetMapping("/today")
  Object view(@RequestAttribute Actor actor) {
    return punches.view(actor);
  }

  @PostMapping("/check-in")
  ResponseEntity<?> punch(@RequestAttribute Actor actor, @RequestBody Map<String, Object> p) {
    var result = punches.punch(actor, p);
    return ResponseEntity.status(result.containsKey("code") ? 200 : 201).body(result);
  }
}
