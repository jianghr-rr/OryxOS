package io.github.oryxlabs.oryxos.core.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.oryxlabs.oryxos.core.config.ProviderDefinition;
import io.github.oryxlabs.oryxos.core.config.RuntimeConfig;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.schedule.ScheduleCoordinator;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;

class AgentLifecycleServiceTest {

  private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

  @TempDir Path tempRoot;

  private static RuntimeConfig sampleConfig() {
    ProviderDefinition deepseek =
        new ProviderDefinition(
            "deepseek",
            "openai_compatible",
            URI.create("https://api.deepseek.com"),
            "/v1/chat/completions",
            "${DEEPSEEK_API_KEY}",
            10,
            Map.of(),
            null);
    return new RuntimeConfig(SHANGHAI, "markdown", Map.of("deepseek", deepseek), Map.of(), "rev-1");
  }

  private static AgentLifecycleService.CreateCommand validCreateCommand(
      String name, boolean withSchedule) {
    List<AgentLifecycleService.ScheduleSpec> schedules =
        withSchedule
            ? List.of(
                new AgentLifecycleService.ScheduleSpec(
                    "morning", "0 0 9 * * *", "Asia/Shanghai", "到点了，按你的技能说明执行。", true, 60))
            : List.of();
    return new AgentLifecycleService.CreateCommand(
        name,
        "每天早上向团队群问好",
        "每天早上定时触发",
        List.of("notify"),
        "你是团队的晨间助手。被触发时发送问候。",
        new AgentLifecycleService.ProviderSpec("deepseek", "deepseek-chat"),
        List.of("notify"),
        List.of(),
        null,
        null,
        null,
        schedules,
        5,
        10);
  }

  private static AgentProfile sampleProfile(String name, List<AgentProfile.Schedule> schedules) {
    return new AgentProfile(
        name,
        "每天早上向团队群问好",
        "deepseek",
        "deepseek-chat",
        List.of("notify"),
        List.of(),
        List.of(),
        Map.of(),
        schedules,
        5,
        10,
        Path.of("/tmp/.oryxos/agents/" + name + "/AGENT.md"),
        "cfg-rev",
        "body-rev");
  }

  @Test
  @DisplayName("创建Agent四步按序执行_写盘后注册目录再注册定时")
  void create_executesFourStepsInOrder() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    Path written = Path.of("/tmp/.oryxos/agents/daily-greeting/AGENT.md");
    AgentProfile derived =
        sampleProfile(
            "daily-greeting",
            List.of(
                new AgentProfile.Schedule(
                    "morning", "0 0 9 * * *", SHANGHAI, "到点了，按你的技能说明执行。", true, 60)));

    when(catalog.exists("daily-greeting")).thenReturn(false);
    when(store.write(eq("daily-greeting"), anyString())).thenReturn(written);
    when(catalog.register(written)).thenReturn(derived);

    AgentLifecycleService.AgentView view =
        lifecycle.create(validCreateCommand("daily-greeting", true));

    assertEquals("daily-greeting", view.name());
    assertEquals("deepseek", view.providerName());
    assertEquals(1, view.schedules().size());

    InOrder inOrder = inOrder(catalog, store, scheduler);
    inOrder.verify(catalog).exists("daily-greeting");
    inOrder.verify(store).write(eq("daily-greeting"), anyString());
    inOrder.verify(catalog).register(written);
    inOrder.verify(scheduler).registerProfile(derived);
  }

  @Test
  @DisplayName("名称冲突在第1步就拒绝_一个文件都不写")
  void create_nameConflictRejectedAtStepOne_writesNoFiles() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    when(catalog.exists("daily-greeting")).thenReturn(true);

    OryxError error =
        assertThrows(
            OryxError.class, () -> lifecycle.create(validCreateCommand("daily-greeting", true)));

    assertEquals("AGENT_ALREADY_EXISTS", error.code());
    verifyNoInteractions(store);
    verifyNoInteractions(scheduler);
    verify(catalog, never()).register(any(Path.class));
  }

  @Test
  @DisplayName("第三步注册失败_必须回滚已写的Skill文件_不留半个Agent")
  void create_stepThreeRegistrationFails_rollsBackWrittenFileWithoutHalfAgent() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    Path written = Path.of("/tmp/.oryxos/agents/half-agent/AGENT.md");
    when(catalog.exists("half-agent")).thenReturn(false);
    when(store.write(eq("half-agent"), anyString())).thenReturn(written);
    doThrow(OryxError.configuration("agent.provider.name (not configured)"))
        .when(catalog)
        .register(written);

    assertThrows(OryxError.class, () -> lifecycle.create(validCreateCommand("half-agent", true)));

    verify(store).delete(written);
    verify(scheduler, never()).registerProfile(any());
    assertFalse(catalog.exists("half-agent"));
  }

  @Test
  @DisplayName("删除必须先停定时_再动索引和文件")
  void delete_unregistersScheduleBeforeRemovingCatalogAndArchiving() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    AgentProfile existing =
        sampleProfile(
            "weather-daily",
            List.of(
                new AgentProfile.Schedule(
                    "weather-morning", "0 0 8 * * *", SHANGHAI, "播报天气", true, 60)));
    when(catalog.find("weather-daily")).thenReturn(existing);

    lifecycle.delete("weather-daily");

    InOrder inOrder = inOrder(scheduler, catalog, store);
    inOrder.verify(scheduler).unregisterProfile(existing);
    inOrder.verify(catalog).remove("weather-daily");
    inOrder.verify(store).archive("weather-daily");
  }

  @Test
  @DisplayName("更新定时规则时_必须先注销旧句柄再注册新句柄")
  void update_schedulesChanged_unregistersOldBeforeRegisteringNew() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    AgentProfile oldProfile =
        sampleProfile(
            "daily-greeting",
            List.of(
                new AgentProfile.Schedule("morning", "0 0 9 * * *", SHANGHAI, "旧问候", true, 60)));
    AgentProfile newProfile =
        sampleProfile(
            "daily-greeting",
            List.of(
                new AgentProfile.Schedule("morning", "0 30 8 * * *", SHANGHAI, "新问候", true, 60)));
    Path written = Path.of("/tmp/.oryxos/agents/daily-greeting/AGENT.md");

    when(catalog.find("daily-greeting")).thenReturn(oldProfile);
    when(store.readRaw("daily-greeting"))
        .thenReturn(
            "---\nschema_version: 1\nname: daily-greeting\ndescription: 旧描述\nprovider:\n"
                + "  name: deepseek\n  model: deepseek-chat\ntools:\n  - notify\n---\n\n旧正文\n");
    when(store.write(eq("daily-greeting"), anyString())).thenReturn(written);
    when(catalog.register(written)).thenReturn(newProfile);

    AgentLifecycleService.UpdateCommand updateCmd =
        new AgentLifecycleService.UpdateCommand(
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(
                new AgentLifecycleService.ScheduleSpec(
                    "morning", "0 30 8 * * *", "Asia/Shanghai", "新问候", true, 60)),
            null,
            null);

    lifecycle.update("daily-greeting", updateCmd);

    InOrder inOrder = inOrder(store, catalog, scheduler);
    inOrder.verify(store).write(eq("daily-greeting"), anyString());
    inOrder.verify(catalog).register(written);
    inOrder.verify(scheduler).unregisterProfile(oldProfile);
    inOrder.verify(scheduler).registerProfile(newProfile);
  }

  @Test
  @DisplayName("查询更新删除不存在的Agent_返回NOT_FOUND")
  void getUpdateDelete_nonexistentAgent_throwsNotFound() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    when(catalog.find("ghost")).thenReturn(null);

    assertEquals("NOT_FOUND", assertThrows(OryxError.class, () -> lifecycle.get("ghost")).code());
    assertEquals(
        "NOT_FOUND",
        assertThrows(
                OryxError.class,
                () ->
                    lifecycle.update(
                        "ghost",
                        new AgentLifecycleService.UpdateCommand(
                            "desc", null, null, null, null, null, null, null, null, null, null,
                            null, null)))
            .code());
    assertEquals(
        "NOT_FOUND", assertThrows(OryxError.class, () -> lifecycle.delete("ghost")).code());
  }

  @Test
  @DisplayName("真实文件系统归档_将整个Agent目录移入archive且不物理删")
  void workspaceAgentStore_archiveMovesDirectoryToArchive() throws Exception {
    WorkspaceHandle workspace = new WorkspaceHandle(tempRoot);
    Clock fixedClock = Clock.fixed(Instant.parse("2026-12-09T08:00:00Z"), ZoneOffset.UTC);
    WorkspaceAgentStore store = new WorkspaceAgentStore(workspace, fixedClock);

    Path written = store.write("daily-greeting", "---\nschema_version: 1\n---\n\nhello\n");
    assertTrue(Files.isRegularFile(written));

    Path archivedDir = store.archive("daily-greeting");
    assertFalse(Files.exists(tempRoot.resolve("agents/daily-greeting")));
    assertTrue(archivedDir.startsWith(tempRoot.resolve("archive")));
    assertTrue(Files.isRegularFile(archivedDir.resolve("AGENT.md")));
    assertTrue(Files.readString(archivedDir.resolve("AGENT.md")).contains("hello"));
  }

  @Test
  @DisplayName("更新定时注册新句柄失败时_回滚恢复原文件和原定时句柄")
  void update_registerNewScheduleFails_restoresFileCatalogAndOldSchedules() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    AgentProfile oldProfile =
        sampleProfile(
            "daily-greeting",
            List.of(
                new AgentProfile.Schedule("morning", "0 0 9 * * *", SHANGHAI, "旧问候", true, 60)));
    AgentProfile newProfile =
        sampleProfile(
            "daily-greeting",
            List.of(
                new AgentProfile.Schedule("morning", "0 30 8 * * *", SHANGHAI, "新问候", true, 60)));
    String backupRaw =
        "---\nschema_version: 1\nname: daily-greeting\ndescription: 旧描述\nprovider:\n"
            + "  name: deepseek\n  model: deepseek-chat\ntools:\n  - notify\n---\n\n旧正文\n";
    Path written = Path.of("/tmp/.oryxos/agents/daily-greeting/AGENT.md");

    when(catalog.find("daily-greeting")).thenReturn(oldProfile);
    when(store.readRaw("daily-greeting")).thenReturn(backupRaw);
    when(store.write(eq("daily-greeting"), anyString())).thenReturn(written);
    when(catalog.register(written)).thenReturn(newProfile).thenReturn(oldProfile);
    doThrow(new OryxError("STORAGE_UNAVAILABLE", "reconcile failed"))
        .when(scheduler)
        .registerProfile(newProfile);

    AgentLifecycleService.UpdateCommand updateCmd =
        new AgentLifecycleService.UpdateCommand(
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(
                new AgentLifecycleService.ScheduleSpec(
                    "morning", "0 30 8 * * *", "Asia/Shanghai", "新问候", true, 60)),
            null,
            null);

    assertThrows(OryxError.class, () -> lifecycle.update("daily-greeting", updateCmd));

    verify(store).write("daily-greeting", backupRaw);
    verify(scheduler).registerProfile(oldProfile);
  }

  @Test
  @DisplayName("请求工具列表含null元素_返回INVALID_INPUT而非NPE")
  void create_nullElementInToolsList_throwsInvalidInput() {
    AgentCatalog catalog = mock(AgentCatalog.class);
    ScheduleCoordinator scheduler = mock(ScheduleCoordinator.class);
    AgentStore store = mock(AgentStore.class);
    AgentLifecycleService lifecycle =
        new AgentLifecycleService(catalog, scheduler, store, sampleConfig());

    when(catalog.exists("bad-tools")).thenReturn(false);
    var toolsWithNull = new java.util.ArrayList<String>();
    toolsWithNull.add("notify");
    toolsWithNull.add(null);
    var cmd =
        new AgentLifecycleService.CreateCommand(
            "bad-tools",
            "desc",
            null,
            null,
            "body",
            new AgentLifecycleService.ProviderSpec("deepseek", "deepseek-chat"),
            toolsWithNull,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    OryxError error = assertThrows(OryxError.class, () -> lifecycle.create(cmd));
    assertEquals("INVALID_INPUT", error.code());
    verifyNoInteractions(store);
  }
}
