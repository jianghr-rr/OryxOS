package io.github.oryxlabs.oryxos.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.oryxlabs.oryxos.core.agent.AgentProfile;
import io.github.oryxlabs.oryxos.core.execution.Execution;
import io.github.oryxlabs.oryxos.core.execution.ExecutionContext;
import io.github.oryxlabs.oryxos.core.execution.ProcessRequest;
import io.github.oryxlabs.oryxos.core.memory.ContextMemory;
import io.github.oryxlabs.oryxos.core.memory.MemoryEntry;
import io.github.oryxlabs.oryxos.core.model.ToolNameMap;
import io.github.oryxlabs.oryxos.core.runtime.ActionDispatcher;
import io.github.oryxlabs.oryxos.core.runtime.Deadline;
import io.github.oryxlabs.oryxos.core.runtime.TimeSource;
import io.github.oryxlabs.oryxos.core.security.Redactor;
import io.github.oryxlabs.oryxos.core.session.SessionHistoryPort;
import io.github.oryxlabs.oryxos.memory.backend.MarkdownMemoryStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("us3-memory")
class LongTermMemoryTest {
  private static final int ARCHIVAL_BUDGET = 4000;
  private static final int ARCHIVAL_FLOOD_COUNT = 500;

  @TempDir Path root;

  @Test
  @DisplayName("截断只裁归档区_核心记忆一字不能少")
  void truncationOnlyTrimsArchival_preservesCoreMemoryIntact() {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      MarkdownMemoryStore store =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      ExecutionContext context = monotonicContext(fixture, "writer");
      assertTrue(store.save("用户叫小王，偏好用 Java", MemoryEntry.Scope.CORE, context).confirmed());
      for (int i = 0; i < ARCHIVAL_FLOOD_COUNT; i++) {
        assertTrue(store.save("归档流水 " + i, MemoryEntry.Scope.ARCHIVAL, context).confirmed());
      }

      MemoryService memoryService =
          new MemoryService(
              (sessionId, turnId, maxTurns) -> new SessionHistoryPort.History(List.of(), List.of()),
              store,
              ARCHIVAL_BUDGET);
      ContextMemory loaded = memoryService.load(context);

      assertTrue(loaded.core().contains("用户叫小王，偏好用 Java"));
      assertFalse(loaded.archival().contains("归档流水 0"));
      assertTrue(loaded.archival().contains("归档流水 499"));
      assertTrue(
          loaded.archival().codePointCount(0, loaded.archival().length()) <= ARCHIVAL_BUDGET);
      assertEquals(ARCHIVAL_FLOOD_COUNT, store.load(MemoryEntry.Scope.ARCHIVAL, context).size());
    }
  }

  @Test
  @DisplayName("写入后立刻可读_不允许有缓存")
  void writtenEntryIsImmediatelyReadable_noCachingAllowed() {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      MarkdownMemoryStore store =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      ExecutionContext context = fixture.context("writer");

      assertTrue(store.save("刚记的事", MemoryEntry.Scope.ARCHIVAL, context).confirmed());
      assertTrue(
          store.load(MemoryEntry.Scope.ARCHIVAL, context).stream()
              .anyMatch(entry -> entry.rawContent().contains("刚记的事")));
      assertFalse(store.recall("刚记的事", context).isEmpty());

      assertTrue(store.save("立即生效的核心偏好", MemoryEntry.Scope.CORE, context).confirmed());
      assertTrue(
          store.load(MemoryEntry.Scope.CORE, context).stream()
              .anyMatch(entry -> entry.rawContent().contains("立即生效的核心偏好")));
    }
  }

  @Test
  @DisplayName("scope 路由到正确区块且 recall 只搜归档区")
  void scopeRoutesToCorrectSection_andRecallSearchesArchivalOnly() throws Exception {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      MarkdownMemoryStore store =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      ExecutionContext context = fixture.context("writer");

      assertTrue(store.save("核心限定词 CORE_FACT_ONLY", MemoryEntry.Scope.CORE, context).confirmed());
      assertTrue(store.save("归档偏好：关注 AI 与芯片", MemoryEntry.Scope.ARCHIVAL, context).confirmed());

      assertEquals(1, store.load(MemoryEntry.Scope.CORE, context).size());
      assertEquals(1, store.load(MemoryEntry.Scope.ARCHIVAL, context).size());

      String rawFile = Files.readString(root.resolve("memory/MEMORY.md"), StandardCharsets.UTF_8);
      assertTrue(rawFile.contains("## CORE"));
      assertTrue(rawFile.contains("## ARCHIVAL"));

      List<MemoryEntry> archivalHits = store.recall("芯片", context);
      assertEquals(1, archivalHits.size());
      assertEquals("归档偏好：关注 AI 与芯片", archivalHits.getFirst().rawContent());
      assertTrue(store.recall("CORE_FACT_ONLY", context).isEmpty());

      MarkdownMemoryStore reopened =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      assertEquals(
          "核心限定词 CORE_FACT_ONLY",
          reopened.load(MemoryEntry.Scope.CORE, fixture.context("reader")).getFirst().rawContent());
      assertEquals(
          "归档偏好：关注 AI 与芯片",
          reopened
              .load(MemoryEntry.Scope.ARCHIVAL, fixture.context("reader"))
              .getFirst()
              .rawContent());
    }
  }

  private static ExecutionContext monotonicContext(MemoryFixture fixture, String agent) {
    AtomicLong millis = new AtomicLong(Instant.parse("2026-11-30T00:00:00Z").toEpochMilli());
    TimeSource clock =
        new TimeSource() {
          @Override
          public long nanoTime() {
            return System.nanoTime();
          }

          @Override
          public Instant instant() {
            return Instant.ofEpochMilli(millis.incrementAndGet());
          }
        };
    Deadline deadline = new Deadline(clock, Duration.ofSeconds(60));
    var permit = fixture.gate.execution(deadline);
    AgentProfile profile =
        new AgentProfile(
            agent,
            agent,
            "test",
            "model",
            List.of("save_memory", "recall_memory"),
            List.of(),
            List.of(),
            Map.of(),
            List.of(),
            10,
            20,
            fixture.workspace.root().resolve("AGENT.md"),
            "revision",
            "body");
    ProcessRequest request = ProcessRequest.manual("cli", "user", agent, null, "remember");
    Execution execution =
        new Execution(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            request,
            "revision",
            clock.instant(),
            deadline.deadlineAt(),
            ZoneId.of("Asia/Shanghai"),
            ToolNameMap.empty());
    return new ExecutionContext(
        fixture.workspace,
        profile,
        execution,
        deadline,
        fixture.gate,
        permit,
        new ActionDispatcher(permit),
        clock,
        new Redactor());
  }
}
