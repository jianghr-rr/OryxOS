package io.github.oryxlabs.oryxos.memory.tool;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.execution.ExecutionContext;
import io.github.oryxlabs.oryxos.core.memory.MemoryEntry;
import io.github.oryxlabs.oryxos.core.tool.ToolResult;
import io.github.oryxlabs.oryxos.memory.MemoryFixture;
import io.github.oryxlabs.oryxos.memory.backend.MarkdownMemoryStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("us3-memory")
class MemoryToolsTest {
  @TempDir Path root;

  @Test
  @DisplayName("save_memory 缺省 scope 写入归档区")
  void saveMemory_defaultsToArchivalWhenScopeOmitted() {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      MarkdownMemoryStore store =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      SaveMemoryTool saveTool = new SaveMemoryTool(store);
      RecallMemoryTool recallTool = new RecallMemoryTool(store);
      ExecutionContext context = fixture.context("agent");

      Map<String, Object> args = Map.of("content", "默认进入归档的会议纪要");
      assertDoesNotThrow(() -> saveTool.authorize(args, context));
      ToolResult saved = saveTool.execute(args, context);
      assertEquals(ToolResult.Outcome.SUCCESS, saved.outcome());

      assertTrue(store.load(MemoryEntry.Scope.CORE, context).isEmpty());
      assertEquals(1, store.load(MemoryEntry.Scope.ARCHIVAL, context).size());
      assertEquals(
          "默认进入归档的会议纪要", store.load(MemoryEntry.Scope.ARCHIVAL, context).getFirst().rawContent());

      ToolResult recalled = recallTool.execute(Map.of("query", "会议纪要"), context);
      assertEquals(ToolResult.Outcome.SUCCESS, recalled.outcome());
      assertTrue(recalled.content().contains("默认进入归档的会议纪要"));
    }
  }

  @Test
  @DisplayName("save_memory 显式路由核心与归档区且不改动只读 USER.md")
  void saveMemory_routesExplicitCoreAndArchivalScopes_withoutModifyingUserMd() throws Exception {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      Path userMd = root.resolve("USER.md");
      String originalUserMd = "# User Profile\n只读初始设定，不得被记忆工具改写。\n";
      Files.writeString(userMd, originalUserMd, StandardCharsets.UTF_8);

      MarkdownMemoryStore store =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      SaveMemoryTool saveTool = new SaveMemoryTool(store);
      RecallMemoryTool recallTool = new RecallMemoryTool(store);
      ExecutionContext context = fixture.context("agent");

      Map<String, Object> coreArgs = Map.of("content", "用户叫小王，核心约束只读", "scope", "CORE");
      saveTool.authorize(coreArgs, context);
      assertEquals(ToolResult.Outcome.SUCCESS, saveTool.execute(coreArgs, context).outcome());

      Map<String, Object> archivalArgs =
          Map.of("content", "上周确定采用 SQLite 单机方案", "scope", "ARCHIVAL");
      saveTool.authorize(archivalArgs, context);
      assertEquals(ToolResult.Outcome.SUCCESS, saveTool.execute(archivalArgs, context).outcome());

      assertEquals(1, store.load(MemoryEntry.Scope.CORE, context).size());
      assertEquals(1, store.load(MemoryEntry.Scope.ARCHIVAL, context).size());

      ToolResult coreQuery = recallTool.execute(Map.of("query", "核心约束"), context);
      assertEquals(ToolResult.Outcome.SUCCESS, coreQuery.outcome());
      assertEquals("No matching archival memory", coreQuery.content());

      context.redactor().register("sk-fixture-secret-token");
      OryxError secretError =
          assertThrows(
              OryxError.class,
              () ->
                  saveTool.authorize(
                      Map.of("content", "token=sk-fixture-secret-token", "scope", "CORE"),
                      context));
      assertEquals("TARGET_DENIED", secretError.code());
      assertEquals(1, store.load(MemoryEntry.Scope.CORE, context).size());
      assertEquals(originalUserMd, Files.readString(userMd, StandardCharsets.UTF_8));
    }
  }

  @Test
  @DisplayName("recall_memory 关键词未命中返回友好提示不抛异常")
  void recallMemory_returnsFriendlyMessageOnMissWithoutThrowing() {
    try (MemoryFixture fixture = new MemoryFixture(root)) {
      MarkdownMemoryStore store =
          new MarkdownMemoryStore(fixture.workspace, fixture.id, fixture.lock);
      SaveMemoryTool saveTool = new SaveMemoryTool(store);
      RecallMemoryTool recallTool = new RecallMemoryTool(store);
      ExecutionContext context = fixture.context("agent");

      Map<String, Object> emptyQuery = Map.of("query", "不存在的关键词");
      assertDoesNotThrow(() -> recallTool.authorize(emptyQuery, context));
      ToolResult missOnEmptyStore =
          assertDoesNotThrow(() -> recallTool.execute(emptyQuery, context));
      assertEquals(ToolResult.Outcome.SUCCESS, missOnEmptyStore.outcome());
      assertEquals("No matching archival memory", missOnEmptyStore.content());

      saveTool.execute(Map.of("content", "每日科技日报关注 AI 与芯片", "scope", "ARCHIVAL"), context);

      ToolResult missAfterSave =
          assertDoesNotThrow(() -> recallTool.execute(Map.of("query", "饮食偏好"), context));
      assertEquals(ToolResult.Outcome.SUCCESS, missAfterSave.outcome());
      assertEquals("No matching archival memory", missAfterSave.content());

      ToolResult hit = recallTool.execute(Map.of("query", "芯片"), context);
      assertEquals(ToolResult.Outcome.SUCCESS, hit.outcome());
      assertTrue(hit.content().contains("每日科技日报关注 AI 与芯片"));
    }
  }
}
