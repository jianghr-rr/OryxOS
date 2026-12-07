package io.github.oryxlabs.oryxos.core.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.oryxlabs.oryxos.core.config.RuntimeConfig;
import io.github.oryxlabs.oryxos.core.config.RuntimeConfigLoader;
import io.github.oryxlabs.oryxos.core.security.Redactor;
import io.github.oryxlabs.oryxos.core.security.SecretResolver;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

@Tag("us1-contract")
class SkillConsistencyTest {
  @TempDir Path root;
  final Redactor redactor = new Redactor();
  static final Map<String, String> ENV =
      Map.of(
          "GOOD_KEY", "fixture-secret",
          "TEAM_WEBHOOK_URL", "https://webhook.example.invalid/team");

  private WorkspaceHandle workspace;
  private RuntimeConfig config;
  private Logger checkerLogger;
  private ListAppender<ILoggingEvent> appender;

  @BeforeEach
  void setUp() throws Exception {
    Files.writeString(
        root.resolve("runtime.yaml"),
        """
        schema_version: 1
        providers:
          example:
            protocol: openai_chat_completions
            endpoint: http://127.0.0.1:1
            completions_path: /chat/completions
            api_key: "${GOOD_KEY}"
        """);
    workspace = new WorkspaceHandle(root);
    config = new RuntimeConfigLoader(ENV, redactor).load(workspace);
    checkerLogger = (Logger) LoggerFactory.getLogger(SkillConsistencyChecker.class);
    appender = new ListAppender<>();
    appender.start();
    checkerLogger.addAppender(appender);
  }

  @AfterEach
  void tearDown() {
    if (checkerLogger != null && appender != null) {
      checkerLogger.detachAppender(appender);
      appender.stop();
    }
  }

  private Path writeAgent(String name, String toolsYaml, String extraFrontmatter) throws Exception {
    Path file = root.resolve("agents/" + name + "/AGENT.md");
    Files.createDirectories(file.getParent());
    Files.writeString(
        file,
        "---\nschema_version: 1\nname: "
            + name
            + "\nprovider: {name: example, model: configured-model}\n"
            + "tools: "
            + toolsYaml
            + "\n"
            + extraFrontmatter
            + "---\nAgent body\n");
    return file;
  }

  private List<String> warnMessages() {
    return appender.list.stream()
        .filter(e -> e.getLevel() == Level.WARN)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  @Test
  @DisplayName("Skill所需工具未在Profile授权_加载时产生明确告警且不越权授予")
  void missingRequiredToolInSkill_emitsClearWarningWithoutGrantingTool() throws Exception {
    Path agentFile = writeAgent("daily-greeting", "[notify]", "");
    Path skillFile = agentFile.getParent().resolve("skills/weather-note.md");
    Files.createDirectories(skillFile.getParent());
    Files.writeString(
        skillFile,
        """
        ---
        name: weather-note
        required_tools:
          - notify
          - http_get
        ---
        Check weather before greeting.
        """);

    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    AgentProfile profile = catalog.require("daily-greeting");

    assertEquals(List.of("notify"), profile.tools());
    List<String> warnings = warnMessages();
    assertEquals(1, warnings.size());
    assertTrue(warnings.getFirst().contains("daily-greeting"));
    assertTrue(warnings.getFirst().contains("skills/weather-note.md"));
    assertTrue(warnings.getFirst().contains("http_get"));
  }

  @Test
  @DisplayName("AGENT.md自身声明未授权required_tools_加载与运行时注册均产生告警")
  void missingRequiredToolInAgentFrontmatter_emitsWarning() throws Exception {
    Path agentFile =
        writeAgent("frontmatter-check", "[notify]", "required_tools: [notify, shell]\n");
    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    assertEquals(List.of("notify"), catalog.require("frontmatter-check").tools());

    List<String> warnings = warnMessages();
    assertEquals(1, warnings.size());
    assertTrue(warnings.getFirst().contains("AGENT.md"));
    assertTrue(warnings.getFirst().contains("shell"));

    appender.list.clear();
    catalog.register(agentFile);
    assertEquals(1, warnMessages().size());
    assertTrue(warnMessages().getFirst().contains("shell"));
  }

  @Test
  @DisplayName("Skill所需工具全部已授权_不产生告警且纯正文子指令安全跳过")
  void allRequiredToolsGranted_emitsNoWarning() throws Exception {
    Path agentFile = writeAgent("daily-greeting", "[notify, http_get]", "");
    Path skillsDir = agentFile.getParent().resolve("skills");
    Files.createDirectories(skillsDir);
    Files.writeString(
        skillsDir.resolve("greeting.md"),
        """
        ---
        name: greeting
        required_tools:
          - notify
        ---
        Say hello.
        """);
    Files.writeString(skillsDir.resolve("plain-notes.md"), "# Notes without frontmatter\n");

    AgentCatalog catalog = AgentCatalog.load(workspace, config, ENV, redactor);
    assertEquals(List.of("notify", "http_get"), catalog.require("daily-greeting").tools());
    assertTrue(warnMessages().isEmpty());
  }

  @Test
  @DisplayName("daily-greeting示例Agent_合法加载且无工具缺失告警")
  void dailyGreetingExample_loadsCleanlyWithConsistentTools() throws Exception {
    Path exampleDir = Path.of("../examples/agents/daily-greeting").toAbsolutePath().normalize();
    if (!Files.exists(exampleDir)) {
      exampleDir = Path.of("examples/agents/daily-greeting").toAbsolutePath().normalize();
    }
    assertTrue(Files.isDirectory(exampleDir), "examples/agents/daily-greeting must exist");

    Path targetDir = root.resolve("agents/daily-greeting");
    Files.createDirectories(targetDir.resolve("skills"));
    Files.copy(exampleDir.resolve("AGENT.md"), targetDir.resolve("AGENT.md"));
    Files.copy(
        exampleDir.resolve("skills/greeting-style.md"),
        targetDir.resolve("skills/greeting-style.md"));

    var secrets = new SecretResolver(ENV, root.resolve("secrets.local.yaml"), redactor);
    AgentProfile profile =
        new AgentDefinitionReader()
            .derive(workspace, targetDir.resolve("AGENT.md"), config, secrets);

    assertEquals("daily-greeting", profile.name());
    assertEquals(List.of("notify"), profile.tools());
    assertEquals(1, profile.schedules().size());
    assertEquals("morning-greeting", profile.schedules().getFirst().id());
    assertEquals("0 0 9 * * *", profile.schedules().getFirst().cron());
    assertTrue(warnMessages().isEmpty());
  }
}
