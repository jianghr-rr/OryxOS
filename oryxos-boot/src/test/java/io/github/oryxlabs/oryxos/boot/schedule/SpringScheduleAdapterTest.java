package io.github.oryxlabs.oryxos.boot.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.oryxlabs.oryxos.core.schedule.ScheduleDefinition;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("us5-schedules")
class SpringScheduleAdapterTest {

  @Test
  @DisplayName("CronTrigger按显式配置时区计算触发时刻而非宿主默认时区")
  void cronTrigger_usesExplicitTimezoneInsteadOfHostDefault() {
    Instant base = Instant.parse("2026-11-13T16:00:01Z");
    ScheduleDefinition shanghai =
        new ScheduleDefinition(
            "demo:shanghai",
            "demo",
            "shanghai",
            "0 0 9 * * *",
            ZoneId.of("Asia/Shanghai"),
            "morning",
            true,
            60);
    ScheduleDefinition newYork =
        new ScheduleDefinition(
            "demo:newyork",
            "demo",
            "newyork",
            "0 0 9 * * *",
            ZoneId.of("America/New_York"),
            "morning",
            true,
            60);

    // 2026-11-13T16:00:01Z is 2026-11-14 00:00:01+08:00 (Asia/Shanghai) -> next 09:00 is 01:00Z
    Instant nextShanghai = SpringScheduleAdapter.next(shanghai, base);
    // 2026-11-13T16:00:01Z is 2026-11-13 11:00:01-05:00 (America/New_York) -> next 09:00 is 14:00Z
    Instant nextNewYork = SpringScheduleAdapter.next(newYork, base);

    assertEquals(Instant.parse("2026-11-14T01:00:00Z"), nextShanghai);
    assertEquals(Instant.parse("2026-11-14T14:00:00Z"), nextNewYork);
    assertNotEquals(nextShanghai, nextNewYork);

    try (var adapter = new SpringScheduleAdapter(Clock.fixed(base, ZoneOffset.UTC))) {
      var regShanghai = adapter.register(shanghai, at -> {});
      var regNewYork = adapter.register(newYork, at -> {});
      try {
        assertEquals(Instant.parse("2026-11-14T01:00:00Z"), regShanghai.nextRunAt());
        assertEquals(Instant.parse("2026-11-14T14:00:00Z"), regNewYork.nextRunAt());
      } finally {
        regShanghai.close();
        regNewYork.close();
      }
    }
  }

  @Test
  @DisplayName("取消定时注册后停止调度并清空下一次触发时间")
  void closeRegistration_cancelsFutureAndClearsNextRunAt() {
    Instant base = Instant.parse("2026-11-13T16:00:01Z");
    ScheduleDefinition definition =
        new ScheduleDefinition(
            "demo:daily",
            "demo",
            "daily",
            "0 0 9 * * *",
            ZoneId.of("Asia/Shanghai"),
            "morning",
            true,
            60);

    try (var adapter = new SpringScheduleAdapter(Clock.fixed(base, ZoneOffset.UTC))) {
      var registration = adapter.register(definition, at -> {});
      assertEquals(Instant.parse("2026-11-14T01:00:00Z"), registration.nextRunAt());
      registration.close();
      assertNull(registration.nextRunAt());
    }
  }
}
