package com.wanchangxin.attendance.application.disposition;

import static org.junit.jupiter.api.Assertions.*;

import com.wanchangxin.attendance.application.checkin.PunchSaved;
import com.wanchangxin.attendance.application.reporting.Reports;
import com.wanchangxin.attendance.application.scheduling.ScheduleChanged;
import com.wanchangxin.attendance.domain.shared.Check;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.*;

/** 测试专用时钟及扫描入口。仅在临时库、回环接口和显式启用的测试进程中运行。 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:mysql://127.0.0.1:${DB_PORT}/${N6_DATABASE}?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8&allowPublicKeyRetrieval=true",
      "spring.data.redis.host=127.0.0.1",
      "spring.data.redis.port=19444",
      "server.address=127.0.0.1",
      "app.scan.cron=-",
      "app.scan.due-cron=-",
      "app.report.month-cron=-",
      "app.face.mode=sdk",
      "app.face.url=https://127.0.0.1:19443/face",
      "app.wifi.trusted-provider=https://127.0.0.1:19443/wifi",
      "app.wifi.allowlist=Office",
      "app.reminder-url=https://127.0.0.1:19443/remind",
      "spring.sql.init.mode=always"
    })
@EnabledIfEnvironmentVariable(named = "N6_DATABASE", matches = "attendance_n6_[a-z0-9]+")
class AcceptanceTest {
  private static final AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2031-12-01T01:00:00Z"));
  private static final String key = UUID.randomUUID().toString();

  @TestConfiguration
  @RestController
  static class Controls {
    @Autowired Disposition disposition;
    @Autowired Reports reports;
    final List<PunchSaved> events = Collections.synchronizedList(new ArrayList<>());

    final List<ScheduleChanged> changes = Collections.synchronizedList(new ArrayList<>());

    @EventListener
    void changed(ScheduleChanged event) {
      changes.add(event);
    }

    @Bean
    @Primary
    static Clock adjustableClock() {
      return new Clock() {
        public ZoneId getZone() {
          return ZoneOffset.UTC;
        }

        public Clock withZone(ZoneId zone) {
          return Clock.fixed(instant(), zone);
        }

        public Instant instant() {
          return now.get();
        }
      };
    }

    @EventListener
    void capture(PunchSaved saved) {
      events.add(saved);
    }

    @PostMapping("/n6")
    Object control(
        @RequestHeader("X-Run") String token, @RequestParam String at, @RequestParam String job) {
      if (!key.equals(token)) throw new IllegalArgumentException();
      now.set(LocalDateTime.parse(at).atZone(Check.ZONE).toInstant());
      switch (job) {
        case "scan" -> disposition.scan();
        case "due" -> disposition.due();
        case "close" -> ReflectionTestUtils.invokeMethod(reports, "closeMonth");
        default -> {}
      }
      if ("changes".equals(job)) return List.copyOf(changes);
      return List.copyOf(events);
    }
  }

  @LocalServerPort int port;

  @Test
  void acceptance() throws Exception {
    var pb = new ProcessBuilder("node", "test/n6/run.cjs").redirectErrorStream(true);
    pb.environment().put("N6_BASE", "http://127.0.0.1:" + port);
    pb.environment().put("N6_KEY", key);
    var process = pb.start();
    try (var lines = process.inputReader(java.nio.charset.StandardCharsets.UTF_8)) {
      lines.lines().forEach(System.out::println);
    }
    assertEquals(0, process.waitFor());
  }
}
