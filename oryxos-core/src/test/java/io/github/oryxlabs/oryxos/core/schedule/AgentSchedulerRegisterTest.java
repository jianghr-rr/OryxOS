package io.github.oryxlabs.oryxos.core.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.oryxlabs.oryxos.core.agent.AgentProfile;
import io.github.oryxlabs.oryxos.core.execution.Execution;
import io.github.oryxlabs.oryxos.core.execution.ExecutionStore;
import io.github.oryxlabs.oryxos.core.runtime.RuntimeGate;
import io.github.oryxlabs.oryxos.core.runtime.TimeSource;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("us5-schedules")
class AgentSchedulerRegisterTest {
  private static final Instant NOW = Instant.parse("2026-12-07T01:00:00Z");

  private static final class MemoryScheduleStore implements ScheduleStore {
    final Map<String, ScheduleState> states = new LinkedHashMap<>();
    final List<ScheduleEvent> events = new CopyOnWriteArrayList<>();
    boolean failNextReconcile;

    @Override
    public void reconcile(List<ScheduleDefinition> definitions, Instant now) {
      if (failNextReconcile) {
        failNextReconcile = false;
        throw new IllegalStateException("Simulated reconcile failure");
      }
      var present = new LinkedHashMap<String, ScheduleDefinition>();
      for (ScheduleDefinition d : definitions) {
        present.put(d.id(), d);
      }
      for (ScheduleDefinition d : definitions) {
        ScheduleState existing = states.get(d.id());
        if (existing == null) {
          states.put(
              d.id(),
              new ScheduleState(
                  d.id(),
                  d.agentName(),
                  d.definitionHash(),
                  d.initiallyEnabled(),
                  true,
                  null,
                  now));
        } else {
          states.put(
              d.id(),
              new ScheduleState(
                  existing.id(),
                  d.agentName(),
                  d.definitionHash(),
                  existing.enabled(),
                  true,
                  existing.lastExecutionId(),
                  now));
        }
      }
      for (var entry : states.entrySet()) {
        if (!present.containsKey(entry.getKey())) {
          ScheduleState existing = entry.getValue();
          entry.setValue(
              new ScheduleState(
                  existing.id(),
                  existing.agentName(),
                  existing.definitionHash(),
                  existing.enabled(),
                  false,
                  existing.lastExecutionId(),
                  now));
        }
      }
    }

    @Override
    public List<ScheduleState> states() {
      return List.copyOf(states.values());
    }

    @Override
    public ScheduleState find(String id) {
      return states.get(id);
    }

    @Override
    public ScheduleState setEnabled(String id, boolean enabled, Instant now) {
      ScheduleState existing = states.get(id);
      ScheduleState updated =
          new ScheduleState(
              existing.id(),
              existing.agentName(),
              existing.definitionHash(),
              enabled,
              existing.configuredPresent(),
              existing.lastExecutionId(),
              now);
      states.put(id, updated);
      return updated;
    }

    @Override
    public void record(ScheduleEvent event) {
      events.add(event);
    }

    @Override
    public List<ScheduleEvent> history(String id, int limit, UUID beforeId) {
      return events.stream().filter(e -> e.scheduleId().equals(id)).limit(limit).toList();
    }
  }

  private static final class RecordingTimer implements ScheduleTimer {
    final List<ScheduleDefinition> registered = new ArrayList<>();
    final List<RecordingRegistration> handles = new ArrayList<>();

    @Override
    public Registration register(ScheduleDefinition definition, Consumer<Instant> trigger) {
      registered.add(definition);
      RecordingRegistration handle = new RecordingRegistration(NOW.plusSeconds(3600));
      handles.add(handle);
      return handle;
    }
  }

  private static final class RecordingRegistration implements ScheduleTimer.Registration {
    private final Instant nextRunAt;
    final AtomicBoolean closed = new AtomicBoolean(false);

    RecordingRegistration(Instant nextRunAt) {
      this.nextRunAt = nextRunAt;
    }

    @Override
    public Instant nextRunAt() {
      return nextRunAt;
    }

    @Override
    public void close() {
      closed.set(true);
    }
  }

  private static final class EmptyExecutions implements ExecutionStore {
    @Override
    public void save(Execution.Snapshot execution) {}

    @Override
    public Execution.Snapshot find(UUID executionId) {
      return null;
    }
  }

  private static final TimeSource FIXED_TIME =
      new TimeSource() {
        @Override
        public Instant instant() {
          return NOW;
        }

        @Override
        public long nanoTime() {
          return 0L;
        }
      };

  private static AgentProfile profileWithSchedules(
      String name, List<AgentProfile.Schedule> schedules) {
    return new AgentProfile(
        name,
        "test agent",
        "good",
        "configured-model",
        List.of("notify"),
        List.of(),
        List.of(),
        Map.of(),
        schedules,
        5,
        20,
        Path.of("/tmp/" + name + "/AGENT.md"),
        "cfg-rev",
        "body-rev");
  }

  @Test
  @DisplayName("运行时注册单个Agent定时任务_句柄表留存且cron与时区与配置一致")
  void registerProfile_retainsHandleInScheduledTasksAndPassesCronAndTimezone() {
    var store = new MemoryScheduleStore();
    var timer = new RecordingTimer();
    try (var coordinator =
        new ScheduleCoordinator(
            List.of(),
            store,
            new EmptyExecutions(),
            () -> null,
            new RuntimeGate(),
            FIXED_TIME,
            timer,
            true)) {
      coordinator.initialize();
      assertTrue(coordinator.scheduledTasks().isEmpty());

      AgentProfile dailyGreeting =
          profileWithSchedules(
              "daily-greeting",
              List.of(
                  new AgentProfile.Schedule(
                      "morning-greeting",
                      "0 0 9 * * *",
                      ZoneId.of("Asia/Shanghai"),
                      "到点了，按你的技能说明执行晨间问候。",
                      true,
                      60)));

      coordinator.registerProfile(dailyGreeting);

      String scheduleId = "daily-greeting:morning-greeting";
      assertTrue(coordinator.scheduledTasks().containsKey(scheduleId));
      assertNotNull(coordinator.scheduledTasks().get(scheduleId));
      assertEquals(1, timer.registered.size());
      ScheduleDefinition captured = timer.registered.getFirst();
      assertEquals(scheduleId, captured.id());
      assertEquals("0 0 9 * * *", captured.cron());
      assertEquals(ZoneId.of("Asia/Shanghai"), captured.timezone());
      assertEquals("到点了，按你的技能说明执行晨间问候。", captured.message());
    }
  }

  @Test
  @DisplayName("运行时注册禁用定时任务_不登记活动定时器句柄")
  void registerProfile_disabledScheduleDoesNotRegisterActiveTimer() {
    var store = new MemoryScheduleStore();
    var timer = new RecordingTimer();
    try (var coordinator =
        new ScheduleCoordinator(
            List.of(),
            store,
            new EmptyExecutions(),
            () -> null,
            new RuntimeGate(),
            FIXED_TIME,
            timer,
            true)) {
      coordinator.initialize();

      AgentProfile disabledProfile =
          profileWithSchedules(
              "daily-greeting",
              List.of(
                  new AgentProfile.Schedule(
                      "morning-greeting",
                      "0 0 9 * * *",
                      ZoneId.of("Asia/Shanghai"),
                      "hi",
                      false,
                      60)));

      coordinator.registerProfile(disabledProfile);

      assertTrue(coordinator.scheduledTasks().isEmpty());
      assertTrue(timer.registered.isEmpty());
      assertNotNull(store.find("daily-greeting:morning-greeting"));
      assertFalse(store.find("daily-greeting:morning-greeting").enabled());
    }
  }

  @Test
  @DisplayName("重复注册同一Agent_更新句柄且关闭旧注册不泄漏")
  void registerProfile_reRegisteringUpdatesHandleWithoutLeakingOldRegistration() {
    var store = new MemoryScheduleStore();
    var timer = new RecordingTimer();
    try (var coordinator =
        new ScheduleCoordinator(
            List.of(),
            store,
            new EmptyExecutions(),
            () -> null,
            new RuntimeGate(),
            FIXED_TIME,
            timer,
            true)) {
      coordinator.initialize();

      AgentProfile v1 =
          profileWithSchedules(
              "daily-greeting",
              List.of(
                  new AgentProfile.Schedule(
                      "morning-greeting",
                      "0 0 9 * * *",
                      ZoneId.of("Asia/Shanghai"),
                      "v1",
                      true,
                      60)));
      coordinator.registerProfile(v1);
      RecordingRegistration firstHandle = timer.handles.getFirst();
      assertFalse(firstHandle.closed.get());

      AgentProfile v2 =
          profileWithSchedules(
              "daily-greeting",
              List.of(
                  new AgentProfile.Schedule(
                      "morning-greeting",
                      "0 30 9 * * *",
                      ZoneId.of("Asia/Shanghai"),
                      "v2",
                      true,
                      60)));
      coordinator.registerProfile(v2);

      assertTrue(firstHandle.closed.get());
      assertEquals(2, timer.registered.size());
      assertEquals("0 30 9 * * *", timer.registered.get(1).cron());
      assertEquals(
          timer.handles.get(1),
          coordinator.scheduledTasks().get("daily-greeting:morning-greeting"));
    }
  }

  @Test
  @DisplayName("运行时注册无定时任务的Agent_不影响已有Agent句柄")
  void registerProfile_emptySchedulesKeepsExistingHandlesIntact() {
    var store = new MemoryScheduleStore();
    var timer = new RecordingTimer();
    try (var coordinator =
        new ScheduleCoordinator(
            List.of(),
            store,
            new EmptyExecutions(),
            () -> null,
            new RuntimeGate(),
            FIXED_TIME,
            timer,
            true)) {
      coordinator.initialize();

      AgentProfile scheduled =
          profileWithSchedules(
              "daily-greeting",
              List.of(
                  new AgentProfile.Schedule(
                      "morning-greeting",
                      "0 0 9 * * *",
                      ZoneId.of("Asia/Shanghai"),
                      "hi",
                      true,
                      60)));
      coordinator.registerProfile(scheduled);
      AgentProfile noSchedule = profileWithSchedules("chat-helper", List.of());
      coordinator.registerProfile(noSchedule);

      assertEquals(1, coordinator.scheduledTasks().size());
      assertTrue(coordinator.scheduledTasks().containsKey("daily-greeting:morning-greeting"));
      assertFalse(timer.handles.getFirst().closed.get());
    }
  }

  @Test
  @DisplayName("持久化reconcile失败时_不修改内存定义且不关闭原有活动定时句柄")
  void registerProfile_reconcileFailureLeavesDefinitionsAndHandlesIntact() {
    var store = new MemoryScheduleStore();
    var timer = new RecordingTimer();
    try (var coordinator =
        new ScheduleCoordinator(
            List.of(),
            store,
            new EmptyExecutions(),
            () -> null,
            new RuntimeGate(),
            FIXED_TIME,
            timer,
            true)) {
      coordinator.initialize();

      AgentProfile v1 =
          profileWithSchedules(
              "daily-greeting",
              List.of(
                  new AgentProfile.Schedule(
                      "morning-greeting",
                      "0 0 9 * * *",
                      ZoneId.of("Asia/Shanghai"),
                      "v1",
                      true,
                      60)));
      coordinator.registerProfile(v1);
      RecordingRegistration firstHandle = timer.handles.getFirst();

      store.failNextReconcile = true;
      AgentProfile v2 =
          profileWithSchedules(
              "daily-greeting",
              List.of(
                  new AgentProfile.Schedule(
                      "morning-greeting",
                      "0 30 9 * * *",
                      ZoneId.of("Asia/Shanghai"),
                      "v2",
                      true,
                      60)));

      assertThrows(IllegalStateException.class, () -> coordinator.registerProfile(v2));
      assertFalse(firstHandle.closed.get());
      assertEquals(
          firstHandle, coordinator.scheduledTasks().get("daily-greeting:morning-greeting"));
      assertEquals(1, timer.registered.size());
    }
  }
}
