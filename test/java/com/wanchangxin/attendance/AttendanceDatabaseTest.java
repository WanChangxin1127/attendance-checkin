package com.wanchangxin.attendance;

import static org.junit.jupiter.api.Assertions.*;

import com.wanchangxin.attendance.application.checkin.Punches;
import com.wanchangxin.attendance.application.scheduling.CalendarService;
import com.wanchangxin.attendance.domain.shared.*;
import com.wanchangxin.attendance.infrastructure.persistence.Store;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "app.scan.cron=-",
      "app.scan.due-cron=-",
      "app.report.month-cron=-",
      "spring.sql.init.mode=never"
    })
@EnabledIfEnvironmentVariable(named = "ATTENDANCE_DB_SELFTEST", matches = "yes")
@Transactional
class AttendanceDatabaseTest {
  private static final LocalDate DAY = LocalDate.of(2030, 12, 31);
  private static final AtomicReference<Instant> NOW = new AtomicReference<>();
  private static final Actor EMPLOYEE = new Actor(1, 1, "演示员工", Role.EMPLOYEE, "employee");
  private static final Actor HR = new Actor(5, 2, "人力资源", Role.HR_ADMIN, "hr");

  @TestConfiguration
  static class FixedTime {
    @Bean
    @Primary
    Clock testClock() {
      return new Clock() {
        @Override
        public ZoneId getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
          return Clock.fixed(instant(), zone);
        }

        @Override
        public Instant instant() {
          return NOW.get();
        }
      };
    }
  }

  @Autowired Punches punches;
  @Autowired CalendarService calendar;
  @Autowired Store db;

  private void at(int hour, int minute) {
    NOW.set(DAY.atTime(hour, minute).atZone(Check.ZONE).toInstant());
  }

  private Map<String, Object> request(String direction, String method) {
    return new HashMap<>(
        Map.of("direction", direction, "checkType", method, "lat", 31.2304, "lng", 121.4737));
  }

  @BeforeEach
  void seed() {
    at(9, 0);
    calendar.batch(HR, List.of(1L), List.of(DAY), 1);
  }

  @Test
  void preserveFirstAndRejectOtherMethod() {
    var original = punches.punch(EMPLOYEE, request("IN", "GPS"));
    at(9, 3);
    assertEquals(original.get("id"), punches.punch(EMPLOYEE, request("IN", "GPS")).get("id"));
    var problem = assertThrows(Problem.class, () -> punches.punch(EMPLOYEE, request("IN", "WIFI")));
    assertEquals(409, problem.status);
    assertEquals(4005, problem.code);
    assertEquals(original.get("checkTime"), problem.data.get("originalCheckTime"));
    assertEquals(
        1,
        db.rows("select id from chk_attendance_record where employee_id=1 and work_date=?", DAY)
            .size());
  }

  @Test
  void cancellationDoesNotPersist() {
    at(17, 45);
    var warning = assertThrows(Problem.class, () -> punches.punch(EMPLOYEE, request("OUT", "GPS")));
    assertEquals(4006, warning.code);
    assertEquals(15L, warning.data.get("minutes"));
    assertEquals(true, warning.data.get("early"));
    assertTrue(
        db.rows("select id from chk_attendance_record where employee_id=1 and work_date=?", DAY)
            .isEmpty());
  }

  @Test
  void earlyThresholdInclusive() {
    at(17, 50);
    var warning = assertThrows(Problem.class, () -> punches.punch(EMPLOYEE, request("OUT", "GPS")));
    assertEquals(10L, warning.data.get("minutes"));
    assertEquals(false, warning.data.get("early"));
  }

  @Test
  void directionsRemainIndependent() {
    punches.punch(EMPLOYEE, request("IN", "GPS"));
    at(9, 3);
    var out = request("OUT", "GPS");
    out.put("earlyOutConfirmed", true);
    assertEquals("VALID", punches.punch(EMPLOYEE, out).get("status"));
    assertEquals(
        2,
        db.rows("select id from chk_attendance_record where employee_id=1 and work_date=?", DAY)
            .size());
  }
}
