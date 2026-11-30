package io.github.oryxlabs.oryxos.core.schedule;

import static io.github.oryxlabs.oryxos.core.react.LoopFixture.reply;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.oryxlabs.oryxos.core.agent.AgentCatalog;
import io.github.oryxlabs.oryxos.core.config.RuntimeConfigLoader;
import io.github.oryxlabs.oryxos.core.context.ContextLoader;
import io.github.oryxlabs.oryxos.core.context.PromptBuilder;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.execution.Execution;
import io.github.oryxlabs.oryxos.core.execution.ExecutionStore;
import io.github.oryxlabs.oryxos.core.execution.ProcessRequest;
import io.github.oryxlabs.oryxos.core.memory.ContextMemory;
import io.github.oryxlabs.oryxos.core.provider.ProviderReply;
import io.github.oryxlabs.oryxos.core.provider.ProviderRequest;
import io.github.oryxlabs.oryxos.core.react.LoopFixture;
import io.github.oryxlabs.oryxos.core.react.ReActLoop;
import io.github.oryxlabs.oryxos.core.runtime.RuntimeGate;
import io.github.oryxlabs.oryxos.core.security.Redactor;
import io.github.oryxlabs.oryxos.core.session.Session;
import io.github.oryxlabs.oryxos.core.session.SessionManager;
import io.github.oryxlabs.oryxos.core.tool.ToolExecutor;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

@Tag("us5-schedules")
class AgentSchedulerTest {
  @TempDir Path root;

  private static final class MemoryExecutions implements ExecutionStore {
    final ConcurrentHashMap<UUID, Execution.Snapshot> saved = new ConcurrentHashMap<>();

    @Override
    public void save(Execution.Snapshot execution) {
      saved.put(execution.id(), execution);
    }

    @Override
    public Execution.Snapshot find(UUID executionId) {
      return saved.get(executionId);
    }
  }

  private static final class MemoryScheduleStore implements ScheduleStore {
    final Map<String, ScheduleState> states = new LinkedHashMap<>();
    final List<ScheduleEvent> events = new CopyOnWriteArrayList<>();
    volatile Consumer<String> onFind = id -> {};

    @Override
    public synchronized void reconcile(List<ScheduleDefinition> definitions, Instant now) {
      var configuredIds = new java.util.HashSet<String>();
      for (var d : definitions) {
        configuredIds.add(d.id());
        var existing = states.get(d.id());
        states.put(
            d.id(),
            new ScheduleState(
                d.id(),
                d.agentName(),
                d.definitionHash(),
                existing == null ? d.initiallyEnabled() : existing.enabled(),
                true,
                existing == null ? null : existing.lastExecutionId(),
                now));
      }
      for (var entry : states.entrySet()) {
        if (!configuredIds.contains(entry.getKey())) {
          var s = entry.getValue();
          states.put(
              entry.getKey(),
              new ScheduleState(
                  s.id(),
                  s.agentName(),
                  s.definitionHash(),
                  s.enabled(),
                  false,
                  s.lastExecutionId(),
                  now));
        }
      }
    }

    @Override
    public synchronized List<ScheduleState> states() {
      return List.copyOf(states.values());
    }

    @Override
    public ScheduleState find(String id) {
      onFind.accept(id);
      synchronized (this) {
        return states.get(id);
      }
    }

    @Override
    public synchronized ScheduleState setEnabled(String id, boolean enabled, Instant now) {
      var existing = states.get(id);
      if (existing == null) {
        throw new OryxError("NOT_FOUND", "Schedule does not exist");
      }
      var updated =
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
    public synchronized void record(ScheduleEvent event) {
      events.add(event);
      if (event.executionId() != null && states.containsKey(event.scheduleId())) {
        var existing = states.get(event.scheduleId());
        states.put(
            event.scheduleId(),
            new ScheduleState(
                existing.id(),
                existing.agentName(),
                existing.definitionHash(),
                existing.enabled(),
                existing.configuredPresent(),
                event.executionId(),
                event.createdAt()));
      }
    }

    @Override
    public synchronized List<ScheduleEvent> history(String id, int limit, UUID beforeId) {
      var filtered = new ArrayList<ScheduleEvent>();
      for (int i = events.size() - 1; i >= 0; i--) {
        var e = events.get(i);
        if (e.scheduleId().equals(id)) {
          filtered.add(e);
        }
      }
      return filtered.size() <= limit
          ? List.copyOf(filtered)
          : List.copyOf(filtered.subList(0, limit));
    }
  }

  private static final class CapturingTimer implements ScheduleTimer {
    final List<ScheduleDefinition> registered = new CopyOnWriteArrayList<>();

    @Override
    public Registration register(ScheduleDefinition definition, Consumer<Instant> trigger) {
      registered.add(definition);
      return new Registration() {
        @Override
        public Instant nextRunAt() {
          return Instant.parse("2026-11-14T01:00:00Z");
        }

        @Override
        public void close() {}
      };
    }
  }

  private final class Harness implements AutoCloseable {
    final LoopFixture fixture;
    final MemoryExecutions executions = new MemoryExecutions();
    final MemoryScheduleStore scheduleStore = new MemoryScheduleStore();
    final CapturingTimer timer = new CapturingTimer();
    final AgentCatalog catalog;
    final List<ScheduleDefinition> definitions;
    final io.github.oryxlabs.oryxos.core.agent.AgentService agentService;
    volatile Function<ProviderRequest, ProviderReply> providerFn = req -> reply("scheduled ok");

    Harness(boolean includeOtherAgent) throws Exception {
      fixture = new LoopFixture(root, 10);
      Files.writeString(
          root.resolve("runtime.yaml"),
          "schema_version: 1\n"
              + "timezone: Asia/Shanghai\n"
              + "providers:\n"
              + "  fixture:\n"
              + "    protocol: openai_chat_completions\n"
              + "    endpoint: http://127.0.0.1:1\n"
              + "    completions_path: /chat/completions\n"
              + "    api_key: '${TEST_KEY}'\n");
      Files.writeString(
          root.resolve("agents/demo/AGENT.md"),
          "---\n"
              + "schema_version: 1\n"
              + "name: demo\n"
              + "provider: {name: fixture, model: model}\n"
              + "tools: [first]\n"
              + "bootstrap: [USER.md]\n"
              + "schedules:\n"
              + "  - id: daily\n"
              + "    cron: '0 0 9 * * *'\n"
              + "    timezone: Asia/Shanghai\n"
              + "    message: 'morning digest'\n"
              + "    enabled: true\n"
              + "    max_duration_seconds: 60\n"
              + "  - id: paused\n"
              + "    cron: '0 30 18 * * *'\n"
              + "    timezone: Asia/Shanghai\n"
              + "    message: 'evening check'\n"
              + "    enabled: false\n"
              + "    max_duration_seconds: 60\n"
              + "---\n"
              + "instructions\n");
      if (includeOtherAgent) {
        Files.createDirectories(root.resolve("agents/other"));
        Files.writeString(
            root.resolve("agents/other/AGENT.md"),
            "---\n"
                + "schema_version: 1\n"
                + "name: other\n"
                + "provider: {name: fixture, model: model}\n"
                + "tools: [first]\n"
                + "bootstrap: [USER.md]\n"
                + "schedules:\n"
                + "  - id: daily\n"
                + "    cron: '0 0 10 * * *'\n"
                + "    timezone: Asia/Shanghai\n"
                + "    message: 'other digest'\n"
                + "    enabled: true\n"
                + "    max_duration_seconds: 60\n"
                + "---\n"
                + "other instructions\n");
      }
      var env = Map.of("TEST_KEY", "fixture-secret");
      var redactor = new Redactor();
      var workspace = new WorkspaceHandle(root);
      var config = new RuntimeConfigLoader(env, redactor).load(workspace);
      catalog = AgentCatalog.load(workspace, config, env, redactor);
      definitions =
          catalog.entries().stream()
              .filter(AgentCatalog.Entry::available)
              .flatMap(entry ->
                  entry.profile().schedules().stream()
                      .map(schedule -> ScheduleDefinition.from(entry.profile(), schedule)))
              .toList();
      SessionManager sessions = fixture.sessions;
      ReActLoop loop =
          new ReActLoop(
              req -> providerFn.apply(req),
              fixture.registry,
              new ToolExecutor(fixture.registry, fixture.sink, d -> {}),
              ctx -> {
                var history =
                    sessions.history(
                        ctx.execution().sessionId(),
                        ctx.execution().turnId(),
                        ctx.agent().maxHistoryTurns());
                return new ContextMemory(history.recent(), history.current(), "", "");
              },
              new PromptBuilder(new ContextLoader()));
      agentService =
          new io.github.oryxlabs.oryxos.core.agent.AgentService(
              workspace,
              catalog,
              sessions,
              executions,
              loop,
              fixture.registry,
              fixture.gate,
              fixture.clock,
              ZoneId.of("Asia/Shanghai"),
              redactor);
    }

    @Override
    public void close() {
      agentService.close();
      fixture.close();
    }
  }

  @Test
  @DisplayName("注册时CronTrigger带上了配置的cron和显式时区")
  void registerAll_passesConfiguredCronAndExplicitTimezoneToTimer() throws Exception {
    try (var h = new Harness(false);
        var coordinator =
            new ScheduleCoordinator(
                h.definitions,
                h.scheduleStore,
                h.executions,
                () -> h.agentService,
                h.fixture.gate,
                h.fixture.clock,
                h.timer,
                true)) {
      coordinator.initialize();

      assertEquals(1, h.timer.registered.size());
      ScheduleDefinition registered = h.timer.registered.getFirst();
      assertEquals("demo:daily", registered.id());
      assertEquals("0 0 9 * * *", registered.cron());
      assertEquals(ZoneId.of("Asia/Shanghai"), registered.timezone());
      assertEquals("morning digest", registered.message());
    }
  }

  @Test
  @DisplayName("上一次还没跑完_本次触发直接跳过")
  void previousRunStillActive_skipsCurrentTriggerWithoutQueuing() throws Exception {
    try (var h = new Harness(true);
        var coordinator =
            new ScheduleCoordinator(
                h.definitions,
                h.scheduleStore,
                h.executions,
                () -> h.agentService,
                h.fixture.gate,
                h.fixture.clock,
                h.timer,
                true)) {
      var demoEntered = new CountDownLatch(1);
      var demoRelease = new CountDownLatch(1);
      var demoCalls = new AtomicInteger();
      var otherCalls = new AtomicInteger();
      h.providerFn =
          req -> {
            if (req.orderedMessages().stream()
                .anyMatch(m -> "morning digest".equals(m.content()))) {
              demoCalls.incrementAndGet();
              demoEntered.countDown();
              try {
                assertTrue(demoRelease.await(5, TimeUnit.SECONDS));
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
              }
              return reply("demo done");
            }
            otherCalls.incrementAndGet();
            return reply("other done");
          };
      coordinator.initialize();

      // 1. First trigger occupies the in-flight execution lock (busy set)
      ScheduleCoordinator.Attempt first =
          coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:00:00Z"));
      assertNotNull(first);
      assertEquals(ScheduleEvent.Status.DISPATCHED, first.event().status());
      assertTrue(demoEntered.await(5, TimeUnit.SECONDS));

      // Overlapping trigger on the same task ID skips immediately without queuing
      ScheduleCoordinator.Attempt overlapped =
          coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:01:00Z"));
      assertNotNull(overlapped);
      assertEquals(ScheduleEvent.Status.SKIPPED_OVERLAP, overlapped.event().status());
      assertEquals("SCHEDULE_BUSY", overlapped.event().reason());
      assertNull(overlapped.execution());
      assertEquals(1, demoCalls.get());

      // A different task ID is not blocked by demo:daily's lock
      ScheduleCoordinator.Attempt otherRun =
          coordinator.scheduled("other:daily", Instant.parse("2026-11-14T02:00:00Z"));
      assertNotNull(otherRun);
      assertEquals(Execution.Status.SUCCEEDED, otherRun.execution().awaitSettled().status());
      assertEquals(1, otherCalls.get());

      demoRelease.countDown();
      assertEquals(Execution.Status.SUCCEEDED, first.execution().awaitSettled().status());

      // 2. Cross-thread contention on per-task admission ReentrantLock also skips immediately
      var lockHeld = new CountDownLatch(1);
      var lockRelease = new CountDownLatch(1);
      var pauseOnce = new AtomicBoolean(true);
      h.scheduleStore.onFind =
          id -> {
            if ("demo:daily".equals(id) && pauseOnce.compareAndSet(true, false)) {
              lockHeld.countDown();
              try {
                lockRelease.await(5, TimeUnit.SECONDS);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            }
          };
      var holderResult = new AtomicReference<ScheduleCoordinator.Attempt>();
      Thread holder =
          Thread.ofVirtual()
              .start(() ->
                  holderResult.set(
                      coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:02:00Z"))));
      try {
        assertTrue(lockHeld.await(5, TimeUnit.SECONDS));
        ScheduleCoordinator.Attempt contended =
            coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:03:00Z"));
        assertNotNull(contended);
        assertEquals(ScheduleEvent.Status.SKIPPED_OVERLAP, contended.event().status());
        assertEquals("SCHEDULE_BUSY", contended.event().reason());
        assertNull(contended.execution());
      } finally {
        lockRelease.countDown();
        holder.join(5000);
      }
      assertNotNull(holderResult.get());
      assertEquals(
          Execution.Status.SUCCEEDED, holderResult.get().execution().awaitSettled().status());
    }
  }

  @Test
  @DisplayName("任务抛异常_不外抛且锁必须被释放")
  void taskThrowsException_doesNotPropagateAndReleasesLock() throws Exception {
    Logger logger = (Logger) LoggerFactory.getLogger(ScheduleCoordinator.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try (var h = new Harness(false)) {
      var dispatchAttempts = new AtomicInteger();
      var shouldThrow = new AtomicBoolean(true);
      try (var coordinator =
          new ScheduleCoordinator(
              h.definitions,
              h.scheduleStore,
              h.executions,
              () -> {
                dispatchAttempts.incrementAndGet();
                if (shouldThrow.compareAndSet(true, false)) {
                  throw new RuntimeException("boom with SECRET_CANARY_TOKEN");
                }
                return h.agentService;
              },
              h.fixture.gate,
              h.fixture.clock,
              h.timer,
              true)) {
        coordinator.initialize();

        ScheduleCoordinator.Attempt first =
            assertDoesNotThrow(
                () -> coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:00:00Z")));
        assertNotNull(first);
        assertEquals(ScheduleEvent.Status.FAILED, first.event().status());
        assertEquals("EXECUTION_FAILED", first.event().reason());
        assertNull(first.execution());

        List<ILoggingEvent> errors =
            appender.list.stream().filter(e -> e.getLevel() == Level.ERROR).toList();
        assertFalse(errors.isEmpty(), "Failed scheduled task must emit an ERROR log");
        String logged = errors.getFirst().getFormattedMessage();
        assertTrue(logged.contains("demo:daily"), "Log must include schedule id: " + logged);
        assertTrue(logged.contains("EXECUTION_FAILED"), "Log must include error code: " + logged);
        assertFalse(
            logged.contains("SECRET_CANARY_TOKEN"),
            "Log must not leak raw exception message secrets");

        // Second trigger proves both ReentrantLock (finally) and busy flag were released
        ScheduleCoordinator.Attempt second =
            assertDoesNotThrow(
                () -> coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:01:00Z")));
        assertNotNull(second);
        assertEquals(ScheduleEvent.Status.DISPATCHED, second.event().status());
        assertEquals(Execution.Status.SUCCEEDED, second.execution().awaitSettled().status());
        assertEquals(2, dispatchAttempts.get());
      }
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
  }

  @Test
  @DisplayName("记录持久化失败_向上抛出以暂停闸门且释放任务锁")
  void recordingFailure_propagatesAndStillReleasesLock() throws Exception {
    try (var h = new Harness(false)) {
      var failRecordingOnce = new AtomicBoolean(true);
      try (var coordinator =
          new ScheduleCoordinator(
              h.definitions,
              h.scheduleStore,
              h.executions,
              () -> {
                if (failRecordingOnce.compareAndSet(true, false)) {
                  throw new OryxError("RECORDING_FAILURE", "injected storage failure");
                }
                return h.agentService;
              },
              h.fixture.gate,
              h.fixture.clock,
              h.timer,
              true)) {
        coordinator.initialize();

        OryxError error =
            assertThrows(
                OryxError.class,
                () -> coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:00:00Z")));
        assertEquals("RECORDING_FAILURE", error.code());

        // Lock and busy flag must be released even when RECORDING_FAILURE propagates
        ScheduleCoordinator.Attempt recovered =
            coordinator.scheduled("demo:daily", Instant.parse("2026-11-14T01:01:00Z"));
        assertNotNull(recovered);
        assertEquals(Execution.Status.SUCCEEDED, recovered.execution().awaitSettled().status());
      }
    }
  }

  @Test
  @DisplayName("会话身份三元组固定进入统一AgentService入口")
  void scheduledTrigger_usesFixedSchedulerIdentityAndUnifiedAgentServiceIngress() throws Exception {
    try (var h = new Harness(false);
        var coordinator =
            new ScheduleCoordinator(
                h.definitions,
                h.scheduleStore,
                h.executions,
                () -> h.agentService,
                h.fixture.gate,
                h.fixture.clock,
                h.timer,
                true)) {
      var promptsSeen = new CopyOnWriteArrayList<String>();
      h.providerFn =
          req -> {
            req.orderedMessages().stream()
                .filter(m -> m.content() != null && m.content().equals("morning digest"))
                .forEach(m -> promptsSeen.add(m.content()));
            return reply("digest complete");
          };
      coordinator.initialize();

      Execution.Snapshot first =
          coordinator
              .scheduled("demo:daily", Instant.parse("2026-11-14T01:00:00Z"))
              .execution()
              .awaitSettled();
      Execution.Snapshot second =
          coordinator
              .scheduled("demo:daily", Instant.parse("2026-11-15T01:00:00Z"))
              .execution()
              .awaitSettled();

      for (Execution.Snapshot snapshot : List.of(first, second)) {
        assertEquals(Execution.Status.SUCCEEDED, snapshot.status());
        assertEquals("scheduler", snapshot.channel());
        assertEquals(ScheduleCoordinator.SYSTEM_USER, snapshot.userId());
        assertEquals("demo", snapshot.agentName());
        assertEquals(ProcessRequest.Trigger.SCHEDULED, snapshot.triggerType());
        assertEquals("demo:daily", snapshot.scheduleId());
        Session session = h.fixture.store.find(snapshot.sessionId());
        assertNotNull(session);
        assertEquals("scheduler", session.channel());
        assertEquals(ScheduleCoordinator.SYSTEM_USER, session.userId());
        assertEquals("demo", session.agentName());
        assertEquals(Session.Kind.ONE_SHOT, session.kind());
        assertEquals(Session.Status.ARCHIVED, session.status());
      }
      assertNotEquals(first.sessionId(), second.sessionId());
      assertEquals(2, promptsSeen.size());
    }
  }

  @Test
  @DisplayName("空定时配置_启动注册零任务且不报错")
  void emptySchedules_initializesCleanlyWithZeroRegistrations() {
    var store = new MemoryScheduleStore();
    var executions = new MemoryExecutions();
    var timer = new CapturingTimer();
    var gate = new RuntimeGate();
    gate.readyAtFirstStartup();
    try (var coordinator =
        new ScheduleCoordinator(
            List.of(),
            store,
            executions,
            () -> {
              throw new AssertionError("AgentService must not be invoked");
            },
            gate,
            new LoopFixture.Clock(),
            timer,
            true)) {
      assertDoesNotThrow(coordinator::initialize);
      assertTrue(timer.registered.isEmpty());
      assertTrue(coordinator.list().isEmpty());
    } finally {
      gate.close();
    }
  }
}
