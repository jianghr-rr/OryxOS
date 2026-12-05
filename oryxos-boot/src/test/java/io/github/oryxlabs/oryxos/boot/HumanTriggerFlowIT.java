package io.github.oryxlabs.oryxos.boot;

import static io.github.oryxlabs.oryxos.boot.support.RuntimeProcess.JSON;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.oryxlabs.oryxos.boot.support.RuntimeProcess;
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
 * Lesson 27 end-to-end reconciliation for human-triggered flows (CLI and REST): verifies
 * table-by-table audit parity, single tool execution, untouched MEMORY.md, failure-path auditing
 * with recovery, and explicit bootstrap validation.
 */
@Tag("integration")
class HumanTriggerFlowIT {

  private static final String AGENT_NAME = "weather-assistant";
  private static final String USER_ID = "alice";
  private static final String WEATHER_PROMPT = "今天北京天气怎么样，穿什么合适";
  private static final String INITIAL_MEMORY = "# Core Memory\n- User prefers concise answers.\n";
  private static final String SOUL_TEXT = "You are a calm and practical weather advisor.";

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
  @DisplayName("人推链路对账_CLI与REST双入口天气穿衣逐表对账一致且不动MEMORY")
  void cliAndRestWeatherFlow_produceIdenticalAuditTrailsAndUntouchedMemory() throws Exception {
    try (WeatherFlowFixture fixture = new WeatherFlowFixture(root)) {
      Path memoryFile = root.resolve("MEMORY.md");
      assertEquals(INITIAL_MEMORY, Files.readString(memoryFile, StandardCharsets.UTF_8));

      // 1. CLI entry: one user question -> two LLM calls + one http_get tool call
      RuntimeProcess.Result cliResult =
          RuntimeProcess.cli(
              root,
              WEATHER_PROMPT + "\n/quit\n",
              "chat",
              "--profile",
              AGENT_NAME,
              "--user",
              USER_ID,
              "--json");
      assertEquals(0, cliResult.exit(), cliResult.stdout() + cliResult.stderr());
      assertEquals(1, cliResult.stdout().lines().count(), "CLI JSON output must be one envelope");

      JsonNode cliData = JSON.readTree(cliResult.stdout()).path("data");
      assertEquals("SUCCEEDED", cliData.path("status").asText());
      assertEquals("cli", cliData.path("identity").path("channel").asText());
      String cliSessionId = cliData.path("sessionId").asText();
      String cliExecutionId = cliData.path("id").asText();
      assertFalse(cliSessionId.isBlank());
      assertFalse(cliExecutionId.isBlank());

      // Verify tool was called exactly once (no double execution) and SOUL.md reached the model
      assertEquals(1, fixture.weatherHits.get(), "http_get must execute exactly once in CLI flow");
      assertTrue(
          fixture.requests.get(0).toString().contains(SOUL_TEXT),
          "Bootstrap SOUL.md must be injected into the model request");

      // Table-by-table reconciliation for CLI flow
      assertEquals(1, countRows("sessions"));
      assertSessionIdentity(cliSessionId, "cli", USER_ID, AGENT_NAME);
      assertEquals(List.of("USER", "ASSISTANT", "TOOL", "ASSISTANT"), messageRoles(cliSessionId));
      assertLlmCalls(cliExecutionId, 2, "SUCCEEDED");
      assertToolInvocations(cliExecutionId, List.of("http_get"), List.of("SUCCESS"));
      assertEquals(
          INITIAL_MEMORY,
          Files.readString(memoryFile, StandardCharsets.UTF_8),
          "MEMORY.md must remain untouched when no memory tool is invoked");

      // 2. REST entry: read CLI session across entrypoints, then replay the exact same prompt
      try (RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
        JsonNode cliHistoryViaRest = serve.data("GET", "/sessions/" + cliSessionId, null, 200);
        assertEquals(
            "cli", cliHistoryViaRest.path("session").path("identity").path("channel").asText());
        assertEquals(4, cliHistoryViaRest.path("messages").size());

        JsonNode createdSession =
            serve
                .call("POST", "/sessions", Map.of("agentName", AGENT_NAME), 201, USER_ID)
                .path("data");
        String restSessionId = createdSession.path("id").asText();
        assertFalse(restSessionId.isBlank());
        assertEquals("http", createdSession.path("identity").path("channel").asText());

        JsonNode restExecution =
            serve
                .call(
                    "POST",
                    "/sessions/" + restSessionId + "/messages",
                    Map.of("content", WEATHER_PROMPT),
                    200,
                    USER_ID)
                .path("data");
        assertEquals("SUCCEEDED", restExecution.path("status").asText());
        assertEquals("http", restExecution.path("identity").path("channel").asText());
        String restExecutionId = restExecution.path("id").asText();

        assertEquals(
            2, fixture.weatherHits.get(), "http_get must execute exactly once in REST flow too");

        // Table-by-table reconciliation for REST flow matches CLI flow exactly
        assertEquals(2, countRows("sessions"));
        assertSessionIdentity(restSessionId, "http", USER_ID, AGENT_NAME);
        assertEquals(
            List.of("USER", "ASSISTANT", "TOOL", "ASSISTANT"), messageRoles(restSessionId));
        assertLlmCalls(restExecutionId, 2, "SUCCEEDED");
        assertToolInvocations(restExecutionId, List.of("http_get"), List.of("SUCCESS"));
        assertEquals(
            INITIAL_MEMORY,
            Files.readString(memoryFile, StandardCharsets.UTF_8),
            "MEMORY.md must still remain untouched after REST flow");
      }
    }
  }

  @Test
  @DisplayName("失败路径对账_Provider失败与Sandbox拦截与工具异常均落审计且下一轮恢复")
  void failurePaths_recordAuditFailuresWithoutCrashingAndNextTurnRecovers() throws Exception {
    try (WeatherFlowFixture fixture = new WeatherFlowFixture(root);
        RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
      String sessionId =
          serve
              .call("POST", "/sessions", Map.of("agentName", AGENT_NAME), 201, USER_ID)
              .path("data")
              .path("id")
              .asText();

      // Path 1: Provider failure (HTTP 500) -> HTTP 503 PROVIDER_UNAVAILABLE + llm_calls FAILED
      fixture.mode = WeatherFlowFixture.Mode.PROVIDER_ERROR;
      JsonNode providerFailEnvelope =
          serve.call(
              "POST",
              "/sessions/" + sessionId + "/messages",
              Map.of("content", "触发 provider 失败"),
              503,
              USER_ID);
      assertEquals("PROVIDER_UNAVAILABLE", providerFailEnvelope.path("code").asText());
      String providerFailExecId = providerFailEnvelope.path("data").path("executionId").asText();
      assertFalse(providerFailExecId.isBlank());
      assertFailedLlmCall(providerFailExecId);

      // Path 2: Sandbox denial -> tool_invocations records DENIED with TARGET_DENIED
      fixture.mode = WeatherFlowFixture.Mode.SANDBOX_DENIED;
      JsonNode sandboxDenyData =
          serve
              .call(
                  "POST",
                  "/sessions/" + sessionId + "/messages",
                  Map.of("content", "访问未授权域名"),
                  200,
                  USER_ID)
              .path("data");
      String sandboxDenyExecId = sandboxDenyData.path("id").asText();
      assertToolInvocations(sandboxDenyExecId, List.of("http_get"), List.of("DENIED"));
      assertToolErrorCode(sandboxDenyExecId, "TARGET_DENIED");

      // Path 3: Tool execution error (HTTP 404 from allowed target) -> tool_invocations records
      // ERROR
      fixture.mode = WeatherFlowFixture.Mode.TOOL_HTTP_ERROR;
      JsonNode toolErrorData =
          serve
              .call(
                  "POST",
                  "/sessions/" + sessionId + "/messages",
                  Map.of("content", "触发上游工具异常"),
                  200,
                  USER_ID)
              .path("data");
      String toolErrorExecId = toolErrorData.path("id").asText();
      assertToolInvocations(toolErrorExecId, List.of("http_get"), List.of("ERROR"));

      // Path 4: Next normal turn on the same session succeeds cleanly
      fixture.mode = WeatherFlowFixture.Mode.DIRECT_REPLY;
      JsonNode recoveryData =
          serve
              .call(
                  "POST",
                  "/sessions/" + sessionId + "/messages",
                  Map.of("content", "下一轮正常对话"),
                  200,
                  USER_ID)
              .path("data");
      assertEquals("SUCCEEDED", recoveryData.path("status").asText());
      assertTrue(recoveryData.path("content").asText().contains("恢复正常"));
    }
  }

  @Test
  @DisplayName("Bootstrap缺失对账_显式引用文件缺失直接报错不静默跳过")
  void missingBootstrapFile_failsExplicitlyInsteadOfSilentSkip() throws Exception {
    try (WeatherFlowFixture fixture = new WeatherFlowFixture(root)) {
      Files.delete(root.resolve("SOUL.md"));
      RuntimeProcess.Result result =
          RuntimeProcess.cli(
              root,
              WEATHER_PROMPT + "\n/quit\n",
              "chat",
              "--profile",
              AGENT_NAME,
              "--user",
              USER_ID,
              "--json");
      assertNotEquals(0, result.exit(), "Missing bootstrap file must fail explicitly");
      assertEquals(
          0,
          fixture.modelCalls.get(),
          "Model must not be called when required bootstrap is missing");
      String combined = result.stdout() + result.stderr();
      assertTrue(
          combined.contains("bootstrap")
              || combined.contains("CONTEXT_UNAVAILABLE")
              || combined.contains("INVALID_CONFIG"),
          "Error output must explicitly report missing bootstrap/config: " + combined);
    }
  }

  private Connection openDb() throws Exception {
    return DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
  }

  private int countRows(String table) throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt = conn.prepareStatement("SELECT count(*) FROM " + table);
        ResultSet rs = stmt.executeQuery()) {
      assertTrue(rs.next());
      return rs.getInt(1);
    }
  }

  private void assertSessionIdentity(
      String sessionId, String expectedChannel, String expectedUser, String expectedAgent)
      throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT channel, user_id, agent_name FROM sessions WHERE id = ?")) {
      stmt.setString(1, sessionId);
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next(), "Session row must exist: " + sessionId);
        assertEquals(expectedChannel, rs.getString("channel"));
        assertEquals(expectedUser, rs.getString("user_id"));
        assertEquals(expectedAgent, rs.getString("agent_name"));
      }
    }
  }

  private List<String> messageRoles(String sessionId) throws Exception {
    List<String> roles = new ArrayList<>();
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT role FROM messages WHERE session_id = ? ORDER BY seq")) {
      stmt.setString(1, sessionId);
      try (ResultSet rs = stmt.executeQuery()) {
        while (rs.next()) {
          roles.add(rs.getString("role"));
        }
      }
    }
    return roles;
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
          assertTrue(rs.getInt("input_tokens") > 0, "input_tokens must be > 0");
          assertTrue(rs.getInt("output_tokens") > 0, "output_tokens must be > 0");
        }
      }
    }
    assertEquals(expectedCount, count, "Unexpected llm_calls count for execution " + executionId);
  }

  private void assertFailedLlmCall(String executionId) throws Exception {
    int failedCount = 0;
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT status, error_code FROM llm_calls WHERE execution_id = ?")) {
      stmt.setString(1, executionId);
      try (ResultSet rs = stmt.executeQuery()) {
        while (rs.next()) {
          if ("FAILED".equals(rs.getString("status"))) {
            failedCount++;
            String errorCode = rs.getString("error_code");
            assertTrue(
                errorCode != null && !errorCode.isBlank(), "FAILED llm_call needs error_code");
          }
        }
      }
    }
    assertEquals(1, failedCount, "Expected exactly 1 FAILED llm_calls row");
  }

  private void assertToolInvocations(
      String executionId, List<String> expectedTools, List<String> expectedStatuses)
      throws Exception {
    List<String> actualTools = new ArrayList<>();
    List<String> actualStatuses = new ArrayList<>();
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT tool_name, status, duration_ms FROM tool_invocations "
                    + "WHERE execution_id = ? ORDER BY started_at, id")) {
      stmt.setString(1, executionId);
      try (ResultSet rs = stmt.executeQuery()) {
        while (rs.next()) {
          actualTools.add(rs.getString("tool_name"));
          actualStatuses.add(rs.getString("status"));
          assertTrue(rs.getLong("duration_ms") >= 0, "duration_ms must be non-negative");
        }
      }
    }
    assertEquals(expectedTools, actualTools);
    assertEquals(expectedStatuses, actualStatuses);
  }

  private void assertToolErrorCode(String executionId, String expectedErrorCode) throws Exception {
    try (Connection conn = openDb();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT error_code FROM tool_invocations WHERE execution_id = ?")) {
      stmt.setString(1, executionId);
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(expectedErrorCode, rs.getString("error_code"));
      }
    }
  }

  private static final class WeatherFlowFixture implements AutoCloseable {

    enum Mode {
      WEATHER_TOOL_FLOW,
      PROVIDER_ERROR,
      SANDBOX_DENIED,
      TOOL_HTTP_ERROR,
      DIRECT_REPLY
    }

    final AtomicInteger modelCalls = new AtomicInteger();
    final AtomicInteger weatherHits = new AtomicInteger();
    final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    volatile Mode mode = Mode.WEATHER_TOOL_FLOW;

    private final HttpServer modelServer;
    private final HttpServer weatherServer;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ObjectMapper mapper = new ObjectMapper();

    WeatherFlowFixture(Path root) throws Exception {
      modelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      weatherServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      modelServer.setExecutor(executor);
      weatherServer.setExecutor(executor);

      weatherServer.createContext(
          "/weather",
          exchange -> {
            weatherHits.incrementAndGet();
            byte[] body =
                "{\"city\":\"Beijing\",\"tempC\":16,\"condition\":\"晴朗微风\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });

      weatherServer.createContext(
          "/fail",
          exchange -> {
            byte[] body = "upstream not found".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });

      modelServer.createContext(
          "/chat/completions",
          exchange -> {
            JsonNode req = mapper.readTree(exchange.getRequestBody());
            requests.add(req);
            int seq = modelCalls.incrementAndGet();

            if (mode == Mode.PROVIDER_ERROR) {
              byte[] err =
                  "{\"error\":\"simulated provider outage\"}".getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().set("Content-Type", "application/json");
              exchange.sendResponseHeaders(500, err.length);
              exchange.getResponseBody().write(err);
              exchange.close();
              return;
            }

            boolean lastWasTool = isLastMessageRoleTool(req);
            Map<String, Object> message;
            String finishReason;

            if (mode == Mode.DIRECT_REPLY || lastWasTool) {
              finishReason = "stop";
              String replyText =
                  mode == Mode.DIRECT_REPLY ? "恢复正常：系统当前状态良好。" : "北京今天16℃晴朗微风，建议穿长袖衬衫配薄外套。";
              message = Map.of("role", "assistant", "content", replyText);
            } else {
              finishReason = "tool_calls";
              String targetUrl;
              if (mode == Mode.SANDBOX_DENIED) {
                targetUrl = "http://127.0.0.1:9/blocked";
              } else if (mode == Mode.TOOL_HTTP_ERROR) {
                targetUrl = "http://127.0.0.1:" + weatherServer.getAddress().getPort() + "/fail";
              } else {
                targetUrl =
                    "http://127.0.0.1:"
                        + weatherServer.getAddress().getPort()
                        + "/weather?city=beijing";
              }
              message =
                  Map.of(
                      "role",
                      "assistant",
                      "content",
                      "",
                      "tool_calls",
                      List.of(
                          Map.of(
                              "id",
                              "call-" + seq,
                              "type",
                              "function",
                              "function",
                              Map.of(
                                  "name",
                                  "http_get",
                                  "arguments",
                                  mapper.writeValueAsString(Map.of("url", targetUrl))))));
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", "chatcmpl-" + seq);
            payload.put("model", "stub-weather-model");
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
                    "prompt_tokens", 120,
                    "completion_tokens", 35,
                    "total_tokens", 155));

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
                      + "  http:\n"
                      + "    allowed_targets: [{scheme: http, host: 127.0.0.1, port: "
                      + weatherServer.getAddress().getPort()
                      + "}]\n"));

      Path secrets = root.resolve("secrets.local.yaml");
      Files.writeString(secrets, "LOCAL_KEY: LOCAL_TEST_KEY\n", StandardCharsets.UTF_8);
      Files.setPosixFilePermissions(secrets, PosixFilePermissions.fromString("rw-------"));

      Files.writeString(root.resolve("SOUL.md"), SOUL_TEXT + "\n", StandardCharsets.UTF_8);
      Files.writeString(root.resolve("MEMORY.md"), INITIAL_MEMORY, StandardCharsets.UTF_8);

      Path agentFile = root.resolve("agents/" + AGENT_NAME + "/AGENT.md");
      Files.createDirectories(agentFile.getParent());
      Files.writeString(
          agentFile,
          "---\n"
              + "schema_version: 1\n"
              + "name: "
              + AGENT_NAME
              + "\n"
              + "provider: {name: local, model: stub-weather-model}\n"
              + "tools: [http_get]\n"
              + "bootstrap: [SOUL.md]\n"
              + "---\n"
              + "查询天气并给出简洁穿衣建议。\n",
          StandardCharsets.UTF_8);

      modelServer.start();
      weatherServer.start();
    }

    private static boolean isLastMessageRoleTool(JsonNode request) {
      JsonNode messages = request.path("messages");
      if (!messages.isArray() || messages.isEmpty()) {
        return false;
      }
      JsonNode last = messages.get(messages.size() - 1);
      return "tool".equals(last.path("role").asText());
    }

    @Override
    public void close() {
      modelServer.stop(0);
      weatherServer.stop(0);
      executor.shutdownNow();
    }
  }
}
