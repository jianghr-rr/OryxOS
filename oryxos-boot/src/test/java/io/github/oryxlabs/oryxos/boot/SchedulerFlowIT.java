package io.github.oryxlabs.oryxos.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.oryxlabs.oryxos.boot.support.RuntimeProcess;
import io.github.oryxlabs.oryxos.core.schedule.ScheduleCoordinator;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceInitializer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Lesson 28 end-to-end reconciliation for clock-triggered flows, notify failure isolation,
 * multi-agent coexistence boundaries, and startup resilience when an MCP server is unreachable.
 */
@Tag("integration")
class SchedulerFlowIT {

  private static final String WEATHER_AGENT = "weather-bot";
  private static final String WEATHER_SCHEDULE_ID = WEATHER_AGENT + ":weather_push";
  private static final String FILE_AGENT = "file-agent";
  private static final String HTTP_AGENT = "http-agent";

  @TempDir Path root;

  @BeforeAll
  static void ensureEvidenceProperties() {
    if (System.getProperty("oryxos.test.evidenceDir") == null) {
      System.setProperty("oryxos.test.evidenceDir", "target/test-evidence");
    }
    if (System.getProperty("oryxos.test.runId") == null) {
      System.setProperty("oryxos.test.runId", "local");
    }
  }

  @Test
  @DisplayName("钟推全链路对账_定时触发查天气并notify推送实收且逐表对账一致")
  void scheduledWeatherAndNotifyFlow_reconcilesTablesAndDeliversWebhook() throws Exception {
    try (SchedulerFixture fixture = new SchedulerFixture(root, SchedulerFixture.Scenario.WEATHER)) {
      try (RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
        waitFor(() -> !fixture.webhookBodies.isEmpty(), Duration.ofSeconds(15));
        serve.call(
            "PUT", "/schedules/" + WEATHER_SCHEDULE_ID + "/enabled", Map.of("enabled", false), 200);
        waitFor(() -> countSucceededExecutions(WEATHER_AGENT) >= 1, Duration.ofSeconds(10));

        String executionId = firstExecutionId(WEATHER_AGENT);
        String sessionId = sessionIdForExecution(executionId);

        assertSessionRow(
            sessionId,
            "scheduler",
            ScheduleCoordinator.SYSTEM_USER,
            WEATHER_AGENT,
            "ONE_SHOT",
            "ARCHIVED");
        assertLlmCalls(executionId, 3, "SUCCEEDED");
        assertToolInvocations(
            executionId, List.of("http_get", "notify"), List.of("SUCCESS", "SUCCESS"));
        assertTrue(
            fixture.webhookBodies.get(0).contains("北京今天16℃"),
            "Webhook must receive the weather advice payload: " + fixture.webhookBodies);
        assertTrue(
            serve.stderr().contains("Registered schedule id=" + WEATHER_SCHEDULE_ID),
            "Startup log must record registered schedule: " + serve.stderr());
      }
    }
  }

  @Test
  @DisplayName("钟推失败路径_notify域外拦截落DENIED且调度器下一次触发照常执行")
  void notifySandboxDenial_recordsDeniedAuditWithoutKillingScheduler() throws Exception {
    try (SchedulerFixture fixture =
        new SchedulerFixture(root, SchedulerFixture.Scenario.NOTIFY_DENY_THEN_ALLOW)) {
      try (RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
        waitFor(() -> !fixture.webhookBodies.isEmpty(), Duration.ofSeconds(20));
        serve.call(
            "PUT", "/schedules/" + WEATHER_SCHEDULE_ID + "/enabled", Map.of("enabled", false), 200);
        waitFor(
            () ->
                countToolOutcome("notify", "DENIED") >= 1
                    && countToolOutcome("notify", "SUCCESS") >= 1,
            Duration.ofSeconds(10));

        assertTrue(
            hasToolErrorCode("notify", "DENIED", "TARGET_DENIED"),
            "Blocked webhook must be audited as DENIED with TARGET_DENIED");
        assertTrue(
            fixture.webhookBodies.get(0).contains("恢复推送成功"),
            "Subsequent scheduled tick must succeed after prior notify denial");
      }
    }
  }

  @Test
  @DisplayName("多Agent并存_工具隔离与会话隔离与定时故障隔离全部生效")
  void multiAgentCoexistence_enforcesToolSessionAndScheduleIsolation() throws Exception {
    try (SchedulerFixture fixture =
        new SchedulerFixture(root, SchedulerFixture.Scenario.MULTI_AGENT)) {
      try (RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
        waitFor(
            () ->
                countExecutionsWithStatus(FILE_AGENT, "FAILED") >= 1
                    && countExecutionsWithStatus(HTTP_AGENT, "SUCCEEDED") >= 1,
            Duration.ofSeconds(15));
        serve.call(
            "PUT", "/schedules/" + FILE_AGENT + ":tick/enabled", Map.of("enabled", false), 200);
        serve.call(
            "PUT", "/schedules/" + HTTP_AGENT + ":tick/enabled", Map.of("enabled", false), 200);

        // 1. Schedule isolation: file-agent failed while http-agent succeeded on the same runtime
        assertTrue(countExecutionsWithStatus(FILE_AGENT, "FAILED") >= 1);
        assertTrue(countExecutionsWithStatus(HTTP_AGENT, "SUCCEEDED") >= 1);

        // 2. Session isolation & Tool isolation via REST conversations
        fixture.failFileAgent = false;
        String fileSession =
            serve
                .call("POST", "/sessions", Map.of("agentName", FILE_AGENT), 201, "alice")
                .path("data")
                .path("id")
                .asText();
        String httpSession =
            serve
                .call("POST", "/sessions", Map.of("agentName", HTTP_AGENT), 201, "alice")
                .path("data")
                .path("id")
                .asText();

        JsonNode fileReply =
            serve.call(
                "POST",
                "/sessions/" + fileSession + "/messages",
                Map.of("content", "请帮我检查文件"),
                200,
                "alice");
        assertEquals("SUCCEEDED", fileReply.path("data").path("status").asText());

        JsonNode httpReply =
            serve.call(
                "POST",
                "/sessions/" + httpSession + "/messages",
                Map.of("content", "请帮我查网页"),
                200,
                "alice");
        assertEquals("SUCCEEDED", httpReply.path("data").path("status").asText());

        // Cross-user access on fileSession must be rejected
        JsonNode mismatch =
            serve.call(
                "POST",
                "/sessions/" + fileSession + "/messages",
                Map.of("content", "越权访问"),
                409,
                "bob");
        assertEquals("SESSION_IDENTITY_MISMATCH", mismatch.path("code").asText());

        // Verify distinct session agent bindings in SQLite
        assertSessionRow(fileSession, "http", "alice", FILE_AGENT, "CONVERSATION", "ACTIVE");
        assertSessionRow(httpSession, "http", "alice", HTTP_AGENT, "CONVERSATION", "ACTIVE");

        // Verify tool isolation in the model requests sent for each agent
        List<String> fileAgentTools = toolNamesForPrompt(fixture.requests, "请帮我检查文件");
        List<String> httpAgentTools = toolNamesForPrompt(fixture.requests, "请帮我查网页");
        assertTrue(
            fileAgentTools.contains("read_file"),
            "file-agent must see read_file: " + fileAgentTools);
        assertFalse(
            fileAgentTools.contains("http_get"),
            "file-agent must NOT see http_get: " + fileAgentTools);
        assertTrue(
            httpAgentTools.contains("http_get"), "http-agent must see http_get: " + httpAgentTools);
        assertFalse(
            httpAgentTools.contains("read_file"),
            "http-agent must NOT see read_file: " + httpAgentTools);
      }
    }
  }

  @Test
  @DisplayName("MCP失联降级_配置坏MCP不拖垮启动且其他Agent照常提供服务")
  void unreachableMcpServer_logsWarningAndDoesNotBlockStartup() throws Exception {
    try (SchedulerFixture fixture =
        new SchedulerFixture(root, SchedulerFixture.Scenario.UNREACHABLE_MCP)) {
      try (RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
        JsonNode health = serve.call("GET", "/api/v1/health", null, 200);
        assertTrue(health.path("data").path("ready").asBoolean());

        JsonNode invoke =
            serve.call(
                "POST",
                "/agents/" + HTTP_AGENT + "/invoke",
                Map.of("content", "健康检查对话"),
                200,
                "alice");
        assertEquals("SUCCEEDED", invoke.path("data").path("status").asText());

        String logs = serve.stderr();
        assertTrue(
            logs.contains("WARN")
                && logs.contains("broken-news")
                && logs.contains("skipping its tools"),
            "Unreachable MCP server must log WARN and skip its tools without crashing startup: "
                + logs);
      }
    }
  }

  private static List<String> toolNamesForPrompt(List<JsonNode> requests, String promptText) {
    for (JsonNode req : requests) {
      if (req.path("messages").toString().contains(promptText)) {
        List<String> names = new ArrayList<>();
        for (JsonNode tool : req.path("tools")) {
          names.add(tool.path("function").path("name").asText());
        }
        return names;
      }
    }
    throw new AssertionError("No model request matched prompt: " + promptText);
  }

  private Connection openDb() throws Exception {
    return DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
  }

  private int countSucceededExecutions(String agentName) throws Exception {
    return countExecutionsWithStatus(agentName, "SUCCEEDED");
  }

  private int countExecutionsWithStatus(String agentName, String status) throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT count(*) FROM executions WHERE agent_name = ? AND status = ?")) {
      stmt.setString(1, agentName);
      stmt.setString(2, status);
      try (ResultSet rs = stmt.executeQuery()) {
        return rs.next() ? rs.getInt(1) : 0;
      }
    }
  }

  private String firstExecutionId(String agentName) throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT id FROM executions WHERE agent_name = ? AND status = 'SUCCEEDED' "
                    + "ORDER BY started_at LIMIT 1")) {
      stmt.setString(1, agentName);
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next(), "Expected at least one SUCCEEDED execution for " + agentName);
        return rs.getString("id");
      }
    }
  }

  private String sessionIdForExecution(String executionId) throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT session_id FROM executions WHERE id = ?")) {
      stmt.setString(1, executionId);
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        return rs.getString("session_id");
      }
    }
  }

  private void assertSessionRow(
      String sessionId,
      String expectedChannel,
      String expectedUser,
      String expectedAgent,
      String expectedKind,
      String expectedStatus)
      throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT channel, user_id, agent_name, kind, status FROM sessions WHERE id = ?")) {
      stmt.setString(1, sessionId);
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next(), "Session row must exist: " + sessionId);
        assertEquals(expectedChannel, rs.getString("channel"));
        assertEquals(expectedUser, rs.getString("user_id"));
        assertEquals(expectedAgent, rs.getString("agent_name"));
        assertEquals(expectedKind, rs.getString("kind"));
        assertEquals(expectedStatus, rs.getString("status"));
      }
    }
  }

  private void assertLlmCalls(String executionId, int expectedCount, String expectedStatus)
      throws Exception {
    int count = 0;
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT status, input_tokens, output_tokens FROM llm_calls "
                    + "WHERE execution_id = ? ORDER BY iteration, attempt")) {
      stmt.setString(1, executionId);
      try (ResultSet rs = stmt.executeQuery()) {
        while (rs.next()) {
          count++;
          assertEquals(expectedStatus, rs.getString("status"));
          assertTrue(rs.getInt("input_tokens") > 0);
          assertTrue(rs.getInt("output_tokens") > 0);
        }
      }
    }
    assertEquals(expectedCount, count, "Unexpected llm_calls count for execution " + executionId);
  }

  private void assertToolInvocations(
      String executionId, List<String> expectedTools, List<String> expectedStatuses)
      throws Exception {
    List<String> actualTools = new ArrayList<>();
    List<String> actualStatuses = new ArrayList<>();
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT tool_name, status FROM tool_invocations "
                    + "WHERE execution_id = ? ORDER BY started_at, id")) {
      stmt.setString(1, executionId);
      try (ResultSet rs = stmt.executeQuery()) {
        while (rs.next()) {
          actualTools.add(rs.getString("tool_name"));
          actualStatuses.add(rs.getString("status"));
        }
      }
    }
    assertEquals(expectedTools, actualTools);
    assertEquals(expectedStatuses, actualStatuses);
  }

  private int countToolOutcome(String toolName, String status) throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT count(*) FROM tool_invocations WHERE tool_name = ? AND status = ?")) {
      stmt.setString(1, toolName);
      stmt.setString(2, status);
      try (ResultSet rs = stmt.executeQuery()) {
        return rs.next() ? rs.getInt(1) : 0;
      }
    }
  }

  private boolean hasToolErrorCode(String toolName, String status, String errorCode)
      throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT count(*) FROM tool_invocations "
                    + "WHERE tool_name = ? AND status = ? AND error_code = ?")) {
      stmt.setString(1, toolName);
      stmt.setString(2, status);
      stmt.setString(3, errorCode);
      try (ResultSet rs = stmt.executeQuery()) {
        return rs.next() && rs.getInt(1) > 0;
      }
    }
  }

  @FunctionalInterface
  private interface Condition {
    boolean test() throws Exception;
  }

  private static void waitFor(Condition condition, Duration timeout) throws Exception {
    long deadline = System.nanoTime() + timeout.toNanos();
    while (System.nanoTime() < deadline) {
      if (condition.test()) {
        return;
      }
      Thread.sleep(50);
    }
    assertTrue(condition.test(), "Condition was not satisfied within " + timeout);
  }

  private static final class SchedulerFixture implements AutoCloseable {

    enum Scenario {
      WEATHER,
      NOTIFY_DENY_THEN_ALLOW,
      MULTI_AGENT,
      UNREACHABLE_MCP
    }

    final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    final List<String> webhookBodies = new CopyOnWriteArrayList<>();
    final AtomicInteger modelCalls = new AtomicInteger();
    final AtomicInteger notifyRuns = new AtomicInteger();
    volatile boolean failFileAgent = true;

    private final HttpServer modelServer;
    private final HttpServer externalServer;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ObjectMapper mapper = new ObjectMapper();

    SchedulerFixture(Path root, Scenario scenario) throws Exception {
      modelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      externalServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      modelServer.setExecutor(executor);
      externalServer.setExecutor(executor);

      int externalPort = externalServer.getAddress().getPort();
      String weatherUrl = "http://127.0.0.1:" + externalPort + "/weather";
      String webhookUrl = "http://127.0.0.1:" + externalPort + "/webhook";

      externalServer.createContext(
          "/weather",
          exchange -> {
            byte[] body =
                "{\"city\":\"Beijing\",\"tempC\":16,\"condition\":\"晴朗微风\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });

      externalServer.createContext(
          "/webhook",
          exchange -> {
            String payload =
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            webhookBodies.add(payload);
            byte[] ok = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
          });

      modelServer.createContext(
          "/chat/completions",
          exchange -> {
            JsonNode req = mapper.readTree(exchange.getRequestBody());
            requests.add(req);
            int seq = modelCalls.incrementAndGet();

            if (scenario == Scenario.MULTI_AGENT
                && failFileAgent
                && req.path("messages").toString().contains("file-agent定时检查")) {
              byte[] err =
                  "{\"error\":\"simulated file-agent failure\"}".getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().set("Content-Type", "application/json");
              exchange.sendResponseHeaders(500, err.length);
              exchange.getResponseBody().write(err);
              exchange.close();
              return;
            }

            Map<String, Object> message;
            String finishReason;
            int toolCount = countToolMessages(req);

            if (scenario == Scenario.WEATHER) {
              if (toolCount == 0) {
                finishReason = "tool_calls";
                message = toolCallMessage("call-" + seq, "http_get", Map.of("url", weatherUrl));
              } else if (toolCount == 1) {
                finishReason = "tool_calls";
                message =
                    toolCallMessage(
                        "call-" + seq,
                        "notify",
                        Map.of("content", "北京今天16℃晴朗微风，建议穿长袖配薄外套。", "targetName", "team_hook"));
              } else {
                finishReason = "stop";
                message = Map.of("role", "assistant", "content", "天气查询并推送完成。");
              }
            } else if (scenario == Scenario.NOTIFY_DENY_THEN_ALLOW) {
              if (toolCount == 0) {
                int run = notifyRuns.incrementAndGet();
                finishReason = "tool_calls";
                if (run == 1) {
                  message =
                      toolCallMessage(
                          "call-" + seq,
                          "notify",
                          Map.of("content", "首次尝试域外推送", "targetName", "blocked_hook"));
                } else {
                  message =
                      toolCallMessage(
                          "call-" + seq,
                          "notify",
                          Map.of(
                              "content", "恢复推送成功：白名单 webhook 正常送达。", "targetName", "allowed_hook"));
                }
              } else {
                finishReason = "stop";
                message = Map.of("role", "assistant", "content", "本轮推送流程已结束。");
              }
            } else {
              finishReason = "stop";
              message = Map.of("role", "assistant", "content", "处理完成。");
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", "chatcmpl-" + seq);
            payload.put("model", "stub-model");
            payload.put(
                "choices",
                List.of(
                    Map.of(
                        "index", 0,
                        "finish_reason", finishReason,
                        "message", message)));
            payload.put(
                "usage",
                Map.of(
                    "prompt_tokens", 100,
                    "completion_tokens", 25,
                    "total_tokens", 125));

            byte[] bytes = mapper.writeValueAsBytes(payload);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
          });

      Path realRoot = root.toRealPath();
      WorkspaceHandle workspace = new WorkspaceHandle(realRoot);
      new WorkspaceInitializer()
          .initialize(
              workspace,
              Map.of(
                  "runtime.yaml",
                  "schema_version: 1\n"
                      + "providers:\n"
                      + "  local:\n"
                      + "    protocol: openai_chat_completions\n"
                      + "    endpoint: http://127.0.0.1:"
                      + modelServer.getAddress().getPort()
                      + "\n"
                      + "    completions_path: /chat/completions\n"
                      + "    api_key: '${LOCAL_KEY}'\n"
                      + "tools:\n"
                      + "  file:\n"
                      + "    allowed_read_paths: ['.']\n"
                      + "  http:\n"
                      + "    allowed_targets: [{scheme: http, host: 127.0.0.1, port: "
                      + externalPort
                      + "}]\n"));

      Path secrets = root.resolve("secrets.local.yaml");
      Files.writeString(
          secrets,
          "LOCAL_KEY: LOCAL_TEST_KEY\n"
              + "WEBHOOK_URL: "
              + webhookUrl
              + "\n"
              + "BLOCKED_WEBHOOK_URL: http://127.0.0.1:9/blocked-hook\n",
          StandardCharsets.UTF_8);
      Files.setPosixFilePermissions(secrets, PosixFilePermissions.fromString("rw-------"));

      if (scenario == Scenario.WEATHER) {
        writeAgent(
            root,
            WEATHER_AGENT,
            "---\n"
                + "schema_version: 1\n"
                + "name: "
                + WEATHER_AGENT
                + "\n"
                + "provider: {name: local, model: stub-model}\n"
                + "tools: [http_get, notify]\n"
                + "bootstrap: []\n"
                + "notify_channels:\n"
                + "  team_hook:\n"
                + "    type: webhook\n"
                + "    url: '${WEBHOOK_URL}'\n"
                + "    payload: {content: '$CONTENT'}\n"
                + "    acknowledgement: {mode: http_2xx}\n"
                + "default_target: team_hook\n"
                + "schedules:\n"
                + "  - id: weather_push\n"
                + "    cron: '* * * * * *'\n"
                + "    message: '查一下北京天气，把穿搭建议推送出去'\n"
                + "    enabled: true\n"
                + "    max_duration_seconds: 60\n"
                + "---\n"
                + "查询天气并推送穿搭建议。\n");
      } else if (scenario == Scenario.NOTIFY_DENY_THEN_ALLOW) {
        writeAgent(
            root,
            WEATHER_AGENT,
            "---\n"
                + "schema_version: 1\n"
                + "name: "
                + WEATHER_AGENT
                + "\n"
                + "provider: {name: local, model: stub-model}\n"
                + "tools: [notify]\n"
                + "bootstrap: []\n"
                + "notify_channels:\n"
                + "  blocked_hook:\n"
                + "    type: webhook\n"
                + "    url: '${BLOCKED_WEBHOOK_URL}'\n"
                + "    payload: {content: '$CONTENT'}\n"
                + "    acknowledgement: {mode: http_2xx}\n"
                + "  allowed_hook:\n"
                + "    type: webhook\n"
                + "    url: '${WEBHOOK_URL}'\n"
                + "    payload: {content: '$CONTENT'}\n"
                + "    acknowledgement: {mode: http_2xx}\n"
                + "default_target: allowed_hook\n"
                + "schedules:\n"
                + "  - id: weather_push\n"
                + "    cron: '* * * * * *'\n"
                + "    message: '定时推送测试'\n"
                + "    enabled: true\n"
                + "    max_duration_seconds: 60\n"
                + "---\n"
                + "按指令调用 notify 推送。\n");
      } else if (scenario == Scenario.MULTI_AGENT) {
        writeAgent(
            root,
            FILE_AGENT,
            "---\n"
                + "schema_version: 1\n"
                + "name: "
                + FILE_AGENT
                + "\n"
                + "provider: {name: local, model: stub-model}\n"
                + "tools: [read_file]\n"
                + "bootstrap: []\n"
                + "schedules:\n"
                + "  - id: tick\n"
                + "    cron: '* * * * * *'\n"
                + "    message: 'file-agent定时检查'\n"
                + "    enabled: true\n"
                + "    max_duration_seconds: 60\n"
                + "---\n"
                + "只负责读取本地文件。\n");
        writeAgent(
            root,
            HTTP_AGENT,
            "---\n"
                + "schema_version: 1\n"
                + "name: "
                + HTTP_AGENT
                + "\n"
                + "provider: {name: local, model: stub-model}\n"
                + "tools: [http_get]\n"
                + "bootstrap: []\n"
                + "schedules:\n"
                + "  - id: tick\n"
                + "    cron: '* * * * * *'\n"
                + "    message: 'http-agent定时拉取'\n"
                + "    enabled: true\n"
                + "    max_duration_seconds: 60\n"
                + "---\n"
                + "只负责 HTTP 请求。\n");
      } else if (scenario == Scenario.UNREACHABLE_MCP) {
        Files.writeString(
            root.resolve("mcp_servers.yaml"),
            "schema_version: 1\n"
                + "servers:\n"
                + "  broken-news:\n"
                + "    transport: stdio\n"
                + "    command: /nonexistent/oryxos-missing-mcp-binary\n"
                + "    args: []\n"
                + "    initialization_timeout_seconds: 2\n"
                + "    request_timeout_seconds: 2\n",
            StandardCharsets.UTF_8);
        writeAgent(
            root,
            "broken-mcp-agent",
            "---\n"
                + "schema_version: 1\n"
                + "name: broken-mcp-agent\n"
                + "provider: {name: local, model: stub-model}\n"
                + "mcp_servers: [broken-news]\n"
                + "tools: []\n"
                + "bootstrap: []\n"
                + "---\n"
                + "依赖不可用 MCP 的测试 Agent。\n");
        writeAgent(
            root,
            HTTP_AGENT,
            "---\n"
                + "schema_version: 1\n"
                + "name: "
                + HTTP_AGENT
                + "\n"
                + "provider: {name: local, model: stub-model}\n"
                + "tools: [http_get]\n"
                + "bootstrap: []\n"
                + "---\n"
                + "正常提供服务的 Agent。\n");
      }

      modelServer.start();
      externalServer.start();
    }

    private Map<String, Object> toolCallMessage(
        String callId, String toolName, Map<String, Object> args) throws java.io.IOException {
      return Map.of(
          "role",
          "assistant",
          "content",
          "",
          "tool_calls",
          List.of(
              Map.of(
                  "id",
                  callId,
                  "type",
                  "function",
                  "function",
                  Map.of("name", toolName, "arguments", mapper.writeValueAsString(args)))));
    }

    private static int countToolMessages(JsonNode req) {
      int count = 0;
      for (JsonNode msg : req.path("messages")) {
        if ("tool".equals(msg.path("role").asText())) {
          count++;
        }
      }
      return count;
    }

    private static void writeAgent(Path root, String name, String content) throws Exception {
      Path file = root.resolve("agents/" + name + "/AGENT.md");
      Files.createDirectories(file.getParent());
      Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
      modelServer.stop(0);
      externalServer.stop(0);
      executor.shutdownNow();
    }
  }
}
