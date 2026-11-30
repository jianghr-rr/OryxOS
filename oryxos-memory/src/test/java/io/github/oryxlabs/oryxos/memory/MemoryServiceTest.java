package io.github.oryxlabs.oryxos.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.oryxlabs.oryxos.core.agent.AgentProfile;
import io.github.oryxlabs.oryxos.core.context.ContextLoader;
import io.github.oryxlabs.oryxos.core.context.PromptBuilder;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.execution.Execution;
import io.github.oryxlabs.oryxos.core.execution.ExecutionContext;
import io.github.oryxlabs.oryxos.core.execution.ProcessRequest;
import io.github.oryxlabs.oryxos.core.memory.ContextMemory;
import io.github.oryxlabs.oryxos.core.memory.LongTermMemoryStore;
import io.github.oryxlabs.oryxos.core.memory.MemoryEntry;
import io.github.oryxlabs.oryxos.core.memory.WriteReceipt;
import io.github.oryxlabs.oryxos.core.model.ChatMessage;
import io.github.oryxlabs.oryxos.core.model.ToolNameMap;
import io.github.oryxlabs.oryxos.core.provider.ProviderRequest;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("us3-memory")
class MemoryServiceTest {
  @TempDir Path root;

  @Test
  @DisplayName("buildContext 返回核心记忆与会话历史组合且归档区不整体注入")
  void buildContext_combinesCoreAndSessionHistoryWithoutUnboundedArchival() throws Exception {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      Path agentFile = root.resolve("agents/digest/AGENT.md");
      Files.createDirectories(agentFile.getParent());
      Files.writeString(
          agentFile,
          "---\nschema_version: 1\nname: digest\n---\n编写每日科技日报。\n",
          StandardCharsets.UTF_8);
      Path userFile = root.resolve("USER.md");
      Files.writeString(userFile, "# User\n偏好简洁中文要点。\n", StandardCharsets.UTF_8);

      ExecutionContext context = promptContext(fixture, agentFile, List.of(userFile));
      MarkdownMemoryStore store =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      assertTrue(store.save("核心设定：用户偏好 Java 与 AI 芯片", MemoryEntry.Scope.CORE, context).confirmed());
      assertTrue(
          store.save("最早归档_" + "旧".repeat(120), MemoryEntry.Scope.ARCHIVAL, context).confirmed());
      assertTrue(
          store
              .save("最新归档_重点关注半导体与大模型基础设施进展综述报告", MemoryEntry.Scope.ARCHIVAL, context)
              .confirmed());

      AtomicInteger historyCalls = new AtomicInteger();
      SessionHistoryPort historyPort =
          (sessionId, turnId, maxTurns) -> {
            historyCalls.incrementAndGet();
            return new SessionHistoryPort.History(
                List.of(
                    ChatMessage.user("上一轮提问"),
                    new ChatMessage(
                        ChatMessage.Role.ASSISTANT, "上一轮回答", List.of(), null, null, null)),
                List.of(ChatMessage.user("今天有哪些 AI 芯片新闻？")));
          };

      int archivalBudget = 24;
      MemoryService service = new MemoryService(historyPort, store, archivalBudget);
      ContextMemory memory = service.load(context);
      ProviderRequest prompt =
          new PromptBuilder(new ContextLoader()).build(context, memory, List.of(), 1);

      assertEquals(1, historyCalls.get());
      assertEquals("核心设定：用户偏好 Java 与 AI 芯片", memory.core());
      assertTrue(memory.archival().codePointCount(0, memory.archival().length()) <= archivalBudget);
      assertTrue(memory.archival().contains("最新归档_重点关注半导体"));
      assertFalse(memory.archival().contains("最早归档_"));

      assertTrue(prompt.systemPrompt().contains("核心设定：用户偏好 Java 与 AI 芯片"));
      assertTrue(prompt.systemPrompt().contains("偏好简洁中文要点"));
      assertFalse(prompt.systemPrompt().contains("最早归档_"));
      assertEquals(3, prompt.orderedMessages().size());
      assertEquals("上一轮提问", prompt.orderedMessages().get(0).content());
      assertEquals("今天有哪些 AI 芯片新闻？", prompt.orderedMessages().get(2).content());
      assertEquals(2, store.load(MemoryEntry.Scope.ARCHIVAL, context).size());
    }
  }

  @Test
  @DisplayName("MemoryService 门面隔离后端实现并拦截凭据进入上下文")
  void buildContext_isolatesPromptFromBackendChoiceAndBlocksSecrets() {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      ExecutionContext context = fixture.context("facade-agent");
      SessionHistoryPort historyPort =
          (sessionId, turnId, maxTurns) ->
              new SessionHistoryPort.History(List.of(), List.of(ChatMessage.user("hello")));

      MarkdownMemoryStore mdStore =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      mdStore.save("共享核心信息", MemoryEntry.Scope.CORE, context);
      mdStore.save("共享归档信息", MemoryEntry.Scope.ARCHIVAL, context);

      InMemoryStore altStore = new InMemoryStore(fixture.id);
      altStore.save("共享核心信息", MemoryEntry.Scope.CORE, context);
      altStore.save("共享归档信息", MemoryEntry.Scope.ARCHIVAL, context);

      ContextMemory mdView = new MemoryService(historyPort, mdStore, 4000).load(context);
      ContextMemory altView = new MemoryService(historyPort, altStore, 4000).load(context);
      assertEquals(mdView.core(), altView.core());
      assertEquals(mdView.archival(), altView.archival());
      assertEquals(mdView.current().size(), altView.current().size());

      context.redactor().register("leaked-api-secret");
      altStore.save("leaked-api-secret", MemoryEntry.Scope.ARCHIVAL, context);
      MemoryService guardedService = new MemoryService(historyPort, altStore, 4000);
      OryxError error = assertThrows(OryxError.class, () -> guardedService.load(context));
      assertEquals("MEMORY_UNAVAILABLE", error.code());
    }
  }

  private static ExecutionContext promptContext(
      MemoryFixture fixture, Path definition, List<Path> bootstrap) {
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
            "digest",
            "digest",
            "test",
            "model",
            List.of("save_memory", "recall_memory"),
            List.of(),
            bootstrap,
            Map.of(),
            List.of(),
            10,
            20,
            definition,
            "revision",
            "编写每日科技日报。");
    ProcessRequest request =
        ProcessRequest.manual("cli", "alice", "digest", null, "今天有哪些 AI 芯片新闻？");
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

  private static final class InMemoryStore implements LongTermMemoryStore {
    private final UUID workspaceId;
    private final List<MemoryEntry> entries = new ArrayList<>();

    private InMemoryStore(UUID workspaceId) {
      this.workspaceId = workspaceId;
    }

    @Override
    public String backend() {
      return "sqlite";
    }

    @Override
    public UUID workspaceId() {
      return workspaceId;
    }

    @Override
    public List<MemoryEntry> load(MemoryEntry.Scope scope, ExecutionContext context) {
      return entries.stream().filter(entry -> entry.scope() == scope).toList();
    }

    @Override
    public WriteReceipt save(String content, MemoryEntry.Scope scope, ExecutionContext context) {
      MemoryEntry entry =
          new MemoryEntry(
              UUID.randomUUID(),
              workspaceId,
              scope,
              content,
              Instant.now(),
              context.execution().id(),
              context.agent().name(),
              backend(),
              MemoryEntry.WriteStatus.CONFIRMED,
              List.of());
      entries.add(entry);
      return new WriteReceipt(
          entry.id(),
          true,
          WriteReceipt.ProjectionState.NOT_REQUIRED,
          MemoryEntry.WriteStatus.CONFIRMED,
          "saved");
    }

    @Override
    public List<MemoryEntry> recall(String query, ExecutionContext context) {
      return entries.stream()
          .filter(entry ->
              entry.scope() == MemoryEntry.Scope.ARCHIVAL && entry.rawContent().contains(query))
          .toList();
    }
  }
}
