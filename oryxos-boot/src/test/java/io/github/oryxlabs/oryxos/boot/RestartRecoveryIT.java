package io.github.oryxlabs.oryxos.boot;

import static org.junit.jupiter.api.Assertions.*;

import io.github.oryxlabs.oryxos.boot.config.*;
import io.github.oryxlabs.oryxos.boot.runtime.BootRuntimeLauncher;
import io.github.oryxlabs.oryxos.boot.support.RuntimeProcess;
import io.github.oryxlabs.oryxos.core.audit.AuditSink;
import io.github.oryxlabs.oryxos.core.execution.ExecutionStore;
import io.github.oryxlabs.oryxos.core.runtime.RuntimeGate;
import io.github.oryxlabs.oryxos.core.session.SessionStore;
import io.github.oryxlabs.oryxos.core.workspace.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

@Tag("integration")
@Tag("storage-faults")
@Tag("restart-recovery")
class RestartRecoveryIT {
  @TempDir Path root;

  @Test
  @org.junit.jupiter.api.Tag("us5-http")
  void productionUsesPersistentPortsAndVersionedTables() throws Exception {
    var workspace = workspace();
    try (var context =
        new BootRuntimeLauncher()
            .start(workspace, Map.of("spring.main.web-application-type", "none"))) {
      assertEquals(
          1,
          context.getBeansOfType(SessionStore.class).size(),
          "Production must supply a persistent SessionStore");
      assertEquals(1, context.getBeansOfType(ExecutionStore.class).size());
      assertTrue(
          context.getBean(SessionStore.class).getClass().getName().contains("JpaSessionStore"));
      assertTrue(context.getBean(AuditSink.class).getClass().getName().contains("JpaAuditSink"));
      assertEquals(RuntimeGate.State.READY, context.getBean(RuntimeGate.class).state());
      try (var c =
              context.getBean(StorageLifecycle.class).resources().dataSource().getConnection();
          var s = c.createStatement();
          var rows = s.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
        var names = new HashSet<String>();
        while (rows.next()) names.add(rows.getString(1));
        assertTrue(
            names.containsAll(
                List.of(
                    "sessions",
                    "messages",
                    "executions",
                    "workspace_state",
                    "llm_calls",
                    "tool_invocations",
                    "incidents",
                    "memory_entries")));
        assertTrue(
            names.containsAll(List.of("scheduled_tasks", "task_executions")),
            "T082 adds persistent schedule state and history");
      }
    }
    assertFalse(WorkspaceProcessLock.isRunning(workspace));
  }

  @Test
  @org.junit.jupiter.api.Tag("us5-http")
  void abandonedRunPausesWithoutReplacingOldEvidence() throws Exception {
    var workspace = workspace();
    var old = UUID.randomUUID();
    var file = root.resolve("runtime/runs/" + old + ".json");
    Files.createDirectories(file.getParent());
    String evidence = "{\"runId\":\"" + old + "\",\"startedAt\":\"2026-11-13T00:00:00Z\"}";
    Files.writeString(file, evidence);
    try (var context =
        new BootRuntimeLauncher()
            .start(workspace, Map.of("spring.main.web-application-type", "none"))) {
      assertEquals(RuntimeGate.State.PAUSED_RECORDING, context.getBean(RuntimeGate.class).state());
      assertEquals(evidence, Files.readString(file));
    }
    assertEquals(evidence, Files.readString(file));
  }

  @Test
  @org.junit.jupiter.api.Tag("us5-http")
  void actualJvmChatResumesStructuredHistoryAndAuditsAfterRestart() throws Exception {
    try (var f = new io.github.oryxlabs.oryxos.boot.support.PersistentFixture(root)) {
      f.useTool = true;
      probe("chat", 0);
      var q = new io.github.oryxlabs.oryxos.storage.query.SqliteReadOnlyQueries(f.workspace);
      var session = q.sessions(100).getFirst();
      var first = q.executions(session.id(), 100).getFirst();
      assertEquals("SUCCEEDED", first.get("status"));
      assertEquals(2, q.modelAttempts(UUID.fromString((String) first.get("id"))).size());
      assertEquals(1, q.toolAttempts(UUID.fromString((String) first.get("id"))).size());
      assertEquals(1, f.receipts.get());
      assertTrue(
          q.history(session.id(), null, 100).stream()
              .allMatch(m -> m.message().providerOpaque() == null));
      assertFalse(
          q.modelAttempts(UUID.fromString((String) first.get("id")))
              .toString()
              .contains("PRIVATE_OPAQUE_CANARY"));
      assertTrue(
          q.modelAttempts(UUID.fromString((String) first.get("id"))).stream()
              .allMatch(m -> m.get("input_tokens") == null && m.get("output_tokens") == null));
      probe("chat", 0, session.id().toString());
      assertEquals(3, f.models.get());
      assertEquals(1, f.receipts.get());
      var messages = f.requests.getLast().path("messages");
      assertEquals(
          2,
          messages.findValuesAsText("content").stream()
              .filter(v -> v.equals("remember this turn"))
              .count());
      assertTrue(messages.toString().contains("PRIVATE_OPAQUE_CANARY"));
      assertTrue(messages.toString().contains("send-1"));
      assertEquals(2, q.executions(session.id(), 100).size());
      assertEquals(6, q.history(session.id(), null, 100).size());
      try (var files = Files.list(root.resolve("runtime/runs"))) {
        assertEquals(0, files.count());
      }
    }
  }

  @Test
  @org.junit.jupiter.api.Tag("us5-http")
  void actualJvmCrashLeavesStartedAttemptAndRequiresRecoveryWithoutReplay() throws Exception {
    try (var f = new io.github.oryxlabs.oryxos.boot.support.PersistentFixture(root)) {
      probe("crash", 23);
      UUID execution = UUID.fromString(Files.readString(root.resolve("probe-execution.txt")));
      List<Path> old;
      try (var files = Files.list(root.resolve("runtime/runs"))) {
        old = files.toList();
      }
      assertEquals(1, old.size());
      String original = Files.readString(old.getFirst());
      try (var c = f.start()) {
        var recovery = c.getBean(io.github.oryxlabs.oryxos.core.runtime.RecoveryPort.class);
        var state = recovery.state();
        assertEquals("PAUSED_RECORDING", state.state());
        assertEquals(original, Files.readString(old.getFirst()));
        assertTrue(
            state.currentIncident().unknownActions().stream()
                .anyMatch(a -> a.executionId().equals(execution)));
        assertFalse(state.currentIncident().detailsComplete());
        assertEquals(
            io.github.oryxlabs.oryxos.core.execution.Execution.Status.INTERRUPTED,
            c.getBean(ExecutionStore.class).find(execution).status());
        assertEquals(0, f.models.get());
        assertEquals(
            "READY",
            recovery
                .recover(
                    new io.github.oryxlabs.oryxos.core.runtime.RecoveryPort.Request(
                        state.incidentId(),
                        true,
                        "Crash inspected; no replay; missing records acknowledged",
                        "reviewer"))
                .state());
        assertEquals(0, f.models.get());
      }
      try (var c = f.start()) {
        assertEquals(RuntimeGate.State.READY, c.getBean(RuntimeGate.class).state());
        assertEquals(0, f.models.get());
      }
    }
  }

  @Test
  @org.junit.jupiter.api.Tag("us5-http")
  void emptySessionSnapshotArchiveAndReadonlyQueriesSurviveRestart() throws Exception {
    try (var f = new io.github.oryxlabs.oryxos.boot.support.PersistentFixture(root)) {
      UUID id;
      try (var c = f.start()) {
        var manager = c.getBean(io.github.oryxlabs.oryxos.core.session.SessionManager.class);
        var profile = c.getBean(ToolConfiguration.CheckedAgents.class).catalog().require("local");
        try (var lease =
            manager.acquire(
                null,
                "cli",
                "alice",
                profile,
                io.github.oryxlabs.oryxos.core.session.Session.Kind.CONVERSATION)) {
          id = lease.session().id();
        }
      }
      Path agent = root.resolve("agents/local/AGENT.md");
      Files.writeString(agent, Files.readString(agent).replace("requested-model", "changed-model"));
      try (var c = f.start()) {
        assertEquals("requested-model", c.getBean(SessionStore.class).find(id).model());
        var service = c.getBean(AgentRuntimeConfiguration.RuntimeAgents.class).require();
        var error =
            assertThrows(
                io.github.oryxlabs.oryxos.core.error.OryxError.class,
                () ->
                    service.process(
                        io.github.oryxlabs.oryxos.core.execution.ProcessRequest.manual(
                            "cli", "alice", "local", id, "continue")));
        assertEquals("SESSION_MODEL_CHANGED", error.code());
        assertEquals(0, f.models.get());
        c.getBean(io.github.oryxlabs.oryxos.core.session.SessionManager.class)
            .archive(id, "cli", "alice", "local");
      }
      var q = new io.github.oryxlabs.oryxos.storage.query.SqliteReadOnlyQueries(f.workspace);
      assertEquals(
          io.github.oryxlabs.oryxos.core.session.Session.Status.ARCHIVED, q.session(id).status());
      assertNotNull(q.session(id).archivedAt());
      assertTrue(q.history(id, null, 100).isEmpty());
      var missing = root.resolve("missing");
      Files.createDirectory(missing);
      assertThrows(
          io.github.oryxlabs.oryxos.core.error.OryxError.class,
          () ->
              new io.github.oryxlabs.oryxos.storage.query.SqliteReadOnlyQueries(
                      new WorkspaceHandle(missing))
                  .sessions(100));
      assertFalse(Files.exists(missing.resolve("oryxos.db")));
    }
  }

  void probe(String mode, int exit, String... more) throws Exception {
    var cmd =
        new ArrayList<>(
            List.of(
                Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "-cp",
                System.getProperty(
                    "surefire.test.class.path", System.getProperty("java.class.path")),
                io.github.oryxlabs.oryxos.boot.support.PersistentRuntimeProbe.class.getName(),
                root.toString(),
                mode));
    cmd.addAll(List.of(more));
    var log = root.resolve("probe-" + UUID.randomUUID() + ".log");
    var builder = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile());
    builder.environment().clear();
    builder.environment().put("PATH", "/usr/bin:/bin");
    var process = builder.start();
    try {
      assertTrue(process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(exit, process.exitValue(), Files.readString(log));
      assertFalse(Files.readString(log).contains("LOCAL_SECRET_CANARY"));
      assertFalse(Files.readString(log).contains("PRIVATE_OPAQUE_CANARY"));
    } finally {
      if (process.isAlive()) process.destroyForcibly().waitFor();
    }
  }

  @Test
  @DisplayName("跨重启恢复_kill重启serve后Session与MEMORY记忆与定时任务与审计四项无损恢复")
  void serveProcessRestart_recoversSessionMemorySchedulesAndContinuousAudit() throws Exception {
    if (System.getProperty("oryxos.test.evidenceDir") == null) {
      System.setProperty("oryxos.test.evidenceDir", "target/test-evidence");
    }
    if (System.getProperty("oryxos.test.runId") == null) {
      System.setProperty("oryxos.test.runId", "local");
    }
    try (var f = new io.github.oryxlabs.oryxos.boot.support.PersistentFixture(root)) {
      String memoryPreference = "User prefers concise Beijing weather reports.";
      UUID workspaceId = WorkspaceInitializer.readId(f.workspace);
      Files.createDirectories(root.resolve("memory"));
      Files.writeString(
          root.resolve("memory/MEMORY.md"),
          new io.github.oryxlabs.oryxos.memory.backend.MemoryTextCodec()
              .encode(
                  workspaceId,
                  List.of(
                      new io.github.oryxlabs.oryxos.core.memory.MemoryEntry(
                          UUID.randomUUID(),
                          workspaceId,
                          io.github.oryxlabs.oryxos.core.memory.MemoryEntry.Scope.CORE,
                          memoryPreference,
                          java.time.Instant.now(),
                          UUID.randomUUID(),
                          "local",
                          "md",
                          io.github.oryxlabs.oryxos.core.memory.MemoryEntry.WriteStatus.CONFIRMED,
                          List.of()))),
          StandardCharsets.UTF_8);
      Path agentFile = root.resolve("agents/local/AGENT.md");
      Files.writeString(
          agentFile,
          Files.readString(agentFile, StandardCharsets.UTF_8)
              .replace(
                  "bootstrap: []\n",
                  "bootstrap: []\nschedules:\n"
                      + "  - id: pulse\n"
                      + "    cron: '* * * * * *'\n"
                      + "    message: '定时心跳任务'\n"
                      + "    enabled: true\n"
                      + "    max_duration_seconds: 60\n"),
          StandardCharsets.UTF_8);

      String sessionId;
      int llmCallsBeforeRestart;
      int modelsBeforeRestart;
      try (var serve1 = new RuntimeProcess(root, "serve")) {
        sessionId =
            serve1
                .call("POST", "/sessions", Map.of("agentName", "local"), 201, "alice")
                .path("data")
                .path("id")
                .asText();
        var reply =
            serve1.call(
                "POST",
                "/sessions/" + sessionId + "/messages",
                Map.of("content", "重启前第一句对话"),
                200,
                "alice");
        assertEquals("SUCCEEDED", reply.path("data").path("status").asText());

        long until = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (countRows("task_executions") == 0 && System.nanoTime() < until) {
          Thread.sleep(50);
        }
        assertTrue(countRows("task_executions") >= 1, "Schedule must trigger before restart");
        llmCallsBeforeRestart = countRows("llm_calls");
        assertTrue(
            llmCallsBeforeRestart >= 2, "Expected chat + scheduled llm_calls before restart");
        modelsBeforeRestart = f.models.get();
      }

      // Restart a brand-new `oryxos serve` JVM on the exact same workspace
      try (var serve2 = new RuntimeProcess(root, "serve")) {
        // 1. Session recovered via REST
        var history = serve2.data("GET", "/sessions/" + sessionId, null, 200);
        assertEquals(sessionId, history.path("session").path("id").asText());
        assertTrue(
            history.path("messages").toString().contains("重启前第一句对话"),
            "Pre-restart session history must survive restart: " + history);

        // 2. Core memory (MEMORY.md) recovered in a fresh conversation
        var freshReply =
            serve2.call("POST", "/agents/local/invoke", Map.of("content", "重启后检查记忆"), 200, "alice");
        assertEquals("SUCCEEDED", freshReply.path("data").path("status").asText());
        assertTrue(
            f.requests.stream()
                .anyMatch(req ->
                    req.path("messages").toString().contains("重启后检查记忆")
                        && req.path("messages").toString().contains(memoryPreference)),
            "MEMORY.md content must be injected into model context after restart");

        // 3. Schedules re-registered on startup and fire automatically again
        assertTrue(
            serve2.stderr().contains("Registered schedule id=local:pulse"),
            "Startup log must show schedule re-registration: " + serve2.stderr());
        long until = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (f.models.get() <= modelsBeforeRestart + 1 && System.nanoTime() < until) {
          Thread.sleep(50);
        }
        assertTrue(
            f.models.get() > modelsBeforeRestart + 1, "Schedule must keep firing after restart");

        // 4. Audit continuity across restart
        int llmCallsAfterRestart = countRows("llm_calls");
        assertTrue(
            llmCallsAfterRestart > llmCallsBeforeRestart,
            "llm_calls must remain continuous across restart");
      }
    }
  }

  private int countRows(String table) throws Exception {
    try (var conn = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
        var stmt = conn.prepareStatement("SELECT count(*) FROM " + table);
        var rs = stmt.executeQuery()) {
      return rs.next() ? rs.getInt(1) : 0;
    }
  }

  WorkspaceHandle workspace() {
    var w = new WorkspaceHandle(root);
    new WorkspaceInitializer()
        .initialize(w, Map.of("runtime.yaml", "schema_version: 1\nproviders: {}\n"));
    return w;
  }
}
