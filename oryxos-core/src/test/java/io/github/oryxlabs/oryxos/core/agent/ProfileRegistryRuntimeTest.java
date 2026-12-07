package io.github.oryxlabs.oryxos.core.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.oryxlabs.oryxos.core.config.RuntimeConfig;
import io.github.oryxlabs.oryxos.core.config.RuntimeConfigLoader;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.execution.ExecutionContext;
import io.github.oryxlabs.oryxos.core.security.Redactor;
import io.github.oryxlabs.oryxos.core.security.SecretResolver;
import io.github.oryxlabs.oryxos.core.tool.OryxTool;
import io.github.oryxlabs.oryxos.core.tool.ToolDescriptor;
import io.github.oryxlabs.oryxos.core.tool.ToolRegistryPort;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("us1-contract")
class ProfileRegistryRuntimeTest {
  @TempDir Path root;
  final Redactor redactor = new Redactor();
  static final Map<String, String> ENV = Map.of("GOOD_KEY", "fixture-secret");

  private WorkspaceHandle workspace;
  private RuntimeConfig config;
  private SecretResolver secrets;

  @BeforeEach
  void setUp() throws Exception {
    Files.writeString(
        root.resolve("runtime.yaml"),
        """
        schema_version: 1
        providers:
          good:
            protocol: openai_chat_completions
            endpoint: http://127.0.0.1:1
            completions_path: /chat/completions
            api_key: "${GOOD_KEY}"
        """);
    workspace = new WorkspaceHandle(root);
    config = new RuntimeConfigLoader(ENV, redactor).load(workspace);
    secrets = new SecretResolver(ENV, root.resolve("secrets.local.yaml"), redactor);
  }

  private Path writeAgent(String name, String providerName, String description, String extra)
      throws Exception {
    Path file = root.resolve("agents/" + name + "/AGENT.md");
    Files.createDirectories(file.getParent());
    Files.writeString(
        file,
        "---\nschema_version: 1\nname: "
            + name
            + "\ndescription: "
            + description
            + "\nprovider: {name: "
            + providerName
            + ", model: configured-model}\n"
            + extra
            + "---\ninitial instructions\n");
    return file;
  }

  @Test
  @DisplayName("运行时注册后立即查询可见")
  void register_makesProfileImmediatelyVisible() throws Exception {
    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    assertThrows(OryxError.class, () -> catalog.require("daily-greeting"));

    Path file = writeAgent("daily-greeting", "good", "晨间问候 Agent", "");
    AgentProfile registered = catalog.register(file);

    assertEquals("daily-greeting", registered.name());
    assertEquals(registered, catalog.require("daily-greeting"));
    assertTrue(
        catalog.entries().stream()
            .anyMatch(e -> e.name().equals("daily-greeting") && e.available()));
  }

  @Test
  @DisplayName("运行时注册与启动加载_必须是同一套校验")
  void runtimeRegistrationAndStartupLoad_shareExactSameValidation() throws Exception {
    Path badFile = writeAgent("broken-agent", "nonexistent-provider", "非法 Agent", "");
    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    AgentDefinitionReader reader = new AgentDefinitionReader();

    OryxError startupEx =
        assertThrows(OryxError.class, () -> reader.derive(workspace, badFile, config, secrets));
    OryxError runtimeFileEx = assertThrows(OryxError.class, () -> catalog.register(badFile));

    assertEquals(startupEx.code(), runtimeFileEx.code());
    assertEquals(startupEx.getMessage(), runtimeFileEx.getMessage());

    AgentProfile badProfile =
        new AgentProfile(
            "broken-agent",
            "非法 Agent",
            "nonexistent-provider",
            "configured-model",
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            List.of(),
            5,
            20,
            badFile,
            "cfg-rev",
            "body-rev");
    OryxError runtimeProfileEx = assertThrows(OryxError.class, () -> catalog.register(badProfile));

    assertEquals(startupEx.code(), runtimeProfileEx.code());
    assertEquals(startupEx.getMessage(), runtimeProfileEx.getMessage());
  }

  @Test
  @DisplayName("运行时注册工具与定时校验与启动路径一致")
  void runtimeRegistration_toolAndCronValidationMatchStartupPath() throws Exception {
    Path missingToolFile = writeAgent("missing-tool", "good", "缺工具 Agent", "tools: [unknown]\n");
    ToolRegistryPort emptyTools =
        new ToolRegistryPort() {
          @Override
          public OryxTool find(String name) {
            return null;
          }

          @Override
          public List<ToolDescriptor> available(AgentProfile profile) {
            return List.of();
          }

          @Override
          public Validation validate(ToolDescriptor descriptor, String arguments) {
            return new Validation(Map.of(), true, Set.of(), "");
          }

          @Override
          public void authorize(
              OryxTool tool, Map<String, Object> arguments, ExecutionContext context) {}
        };

    AgentCatalog startupCatalog =
        AgentCatalog.load(workspace, config, ENV, redactor)
            .validateTools(emptyTools, server -> true)
            .validateSchedules(cron -> false);
    OryxError startupToolEx =
        assertThrows(OryxError.class, () -> startupCatalog.require("missing-tool"));

    AgentCatalog runtimeCatalog =
        AgentCatalog.load(workspace, config, ENV, redactor)
            .validateTools(emptyTools, server -> true)
            .validateSchedules(cron -> true);
    OryxError runtimeToolEx =
        assertThrows(OryxError.class, () -> runtimeCatalog.register(missingToolFile));

    assertEquals(startupToolEx.code(), runtimeToolEx.code());
    assertEquals(startupToolEx.getMessage(), runtimeToolEx.getMessage());

    Path badCronFile =
        writeAgent(
            "bad-cron",
            "good",
            "非法定时",
            "schedules:\n  - id: s1\n    cron: '0 0 9 * * *'\n    message: hi\n");
    AgentCatalog startupCronCatalog =
        AgentCatalog.load(workspace, config, ENV, redactor)
            .validateTools(emptyTools, server -> true)
            .validateSchedules(cron -> false);
    OryxError startupCronEx =
        assertThrows(OryxError.class, () -> startupCronCatalog.require("bad-cron"));
    OryxError runtimeCronEx =
        assertThrows(OryxError.class, () -> startupCronCatalog.register(badCronFile));

    assertEquals(startupCronEx.code(), runtimeCronEx.code());
    assertEquals(startupCronEx.getMessage(), runtimeCronEx.getMessage());
  }

  @Test
  @DisplayName("非法运行时注册失败_不污染已有合法Agent条目")
  void invalidRuntimeRegistration_doesNotCorruptExistingEntries() throws Exception {
    Path goodFile = writeAgent("daily-greeting", "good", "初始版本", "");
    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    AgentProfile original = catalog.require("daily-greeting");

    AgentProfile invalidOverride =
        new AgentProfile(
            "daily-greeting",
            "破坏版本",
            "nonexistent-provider",
            "configured-model",
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            List.of(),
            5,
            20,
            goodFile,
            "cfg-rev-2",
            "body-rev-2");

    assertThrows(OryxError.class, () -> catalog.register(invalidOverride));
    assertEquals(original, catalog.require("daily-greeting"));
  }

  @Test
  @DisplayName("同名合法Agent重复注册_原子更新并立即可见")
  void reRegisteringValidProfile_updatesAtomically() throws Exception {
    Path file = writeAgent("daily-greeting", "good", "版本一", "");
    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    assertEquals("版本一", catalog.require("daily-greeting").description());

    writeAgent("daily-greeting", "good", "版本二", "");
    catalog.register(file);

    assertEquals("版本二", catalog.require("daily-greeting").description());
  }

  @Test
  @DisplayName("require(null)抛出受控OryxError且多个非法目录均保留诊断条目")
  void requireNullAndMultipleInvalidDirectories_preserveDiagnosticsAndErrorContract()
      throws Exception {
    Files.createDirectories(root.resolve("agents/Bad_One"));
    Files.createDirectories(root.resolve("agents/Bad_Two"));
    writeAgent("good", "good", "正常 Agent", "");

    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    OryxError nullEx = assertThrows(OryxError.class, () -> catalog.require(null));
    assertEquals("AGENT_UNAVAILABLE", nullEx.code());
    assertEquals(3, catalog.entries().size());
    assertEquals(
        2,
        catalog.entries().stream()
            .filter(e -> e.name().equals("[invalid directory name]") && !e.available())
            .count());
  }
}
