package com.wanchangxin.attendance;

import static org.junit.jupiter.api.Assertions.*;

import com.wanchangxin.attendance.domain.checkin.Geofence;
import com.wanchangxin.attendance.domain.checkin.PunchDirection;
import com.wanchangxin.attendance.domain.scheduling.Shift;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AttendanceRulesTest {
  private final LocalDate day = LocalDate.of(2026, 12, 31);
  private final Shift standard =
      new Shift(
          "日班",
          LocalTime.of(9, 0),
          LocalTime.of(18, 0),
          LocalTime.NOON,
          LocalTime.of(13, 0),
          null,
          null);

  @ParameterizedTest
  @CsvSource({"11:30,150", "12:30,180", "13:00,180", "18:00,480"})
  void deductOverlapOnly(LocalTime out, int minutes) {
    assertEquals(minutes, standard.worked(day, day.atTime(9, 0), day.atTime(out)));
  }

  @Test
  void overnight() {
    var night =
        new Shift(
            "夜班",
            LocalTime.of(23, 0),
            LocalTime.of(7, 0),
            LocalTime.of(2, 0),
            LocalTime.of(2, 30),
            10,
            10);
    assertEquals(LocalDateTime.of(2027, 1, 1, 7, 0), night.finish(day));
    assertEquals(450, night.worked(day, day.atTime(23, 0), night.finish(day)));
  }

  @Test
  void incomplete() {
    assertEquals(0, standard.worked(day, null, day.atTime(18, 0)));
  }

  @Test
  void invalidRest() {
    assertThrows(
        Problem.class,
        () ->
            new Shift(
                "日班",
                LocalTime.of(9, 0),
                LocalTime.of(18, 0),
                LocalTime.of(8, 0),
                LocalTime.NOON,
                null,
                null));
  }

  @Test
  void location() {
    var fence = new Geofence(31, 121, 200);
    assertTrue(fence.contains(31 + 199 / 111195d, 121));
    assertFalse(fence.contains(31 + 201 / 111195d, 121));
  }

  @Test
  void directions() {
    assertTrue(PunchDirection.OUT.needsConfirmation(day.atTime(17, 50), standard.finish(day)));
    assertFalse(PunchDirection.IN.needsConfirmation(day.atTime(17, 50), standard.finish(day)));
    assertFalse(PunchDirection.OUT.needsConfirmation(day.atTime(18, 0), standard.finish(day)));
  }

  @Test
  void departmentScope() {
    var manager = new Actor(4, 1, "主管", Role.SUPERVISOR, "manager");
    manager.approve(1);
    assertThrows(Problem.class, () -> manager.approve(2));
    assertThrows(Problem.class, manager::hr);
  }

  @Test
  void databaseTime() {
    assertEquals(day.atTime(9, 0), Check.local(day.atTime(1, 0)));
    assertEquals(day.atTime(9, 0), Check.local(Check.utc(day.atTime(9, 0))));
  }
}
