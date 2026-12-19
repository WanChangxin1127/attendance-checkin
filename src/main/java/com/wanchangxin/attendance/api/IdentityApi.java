package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.identity.Sessions;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
class IdentityApi {
  private final Sessions sessions;

  IdentityApi(Sessions sessions) {
    this.sessions = sessions;
  }

  @PostMapping("/login")
  Object login(@RequestBody Map<String, Object> p) {
    return sessions.login(p);
  }

  @GetMapping("/me")
  Actor me(@RequestAttribute Actor actor) {
    return actor;
  }

  @PostMapping("/logout")
  void logout(@RequestAttribute Actor actor) {
    sessions.logout(actor);
  }
}
