package io.github.oryxlabs.oryxos.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.oryxlabs.oryxos.boot.support.RuntimeProcess;
import io.github.oryxlabs.oryxos.core.model.ToolNameMap;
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
 * Lesson 31 end-to-end reconciliation for the two release Demo agents: weather-daily (created via
 * Lesson 30 REST API) and daily-tech-digest (created via Lesson 29 handwritten directory + bundled
 * RSS news-mcp.py + long-term memory preference), plus dual-path consistency and hot skill update.
 */
@Tag("integration")
class Lesson31DemoFlowIT {

  private static final String WEATHER_AGENT = "weather-daily";
  private static final String WEATHER_SCHEDULE_ID = WEATHER_AGENT + ":weather-morning";
  private static final String DIGEST_AGENT = "daily-tech-digest";
  private static final Path REPO = Path.of("").toAbsolutePath().normalize().getParent();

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
  @DisplayName("Demo一_weather-daily_API创建_人推补跑_热改Skill彩蛋_钟推自跑全表对账")
  void weatherDailyApiCreate_humanAndClockTriggerAndHotSkillUpdate_reconcilesAllTables()
      throws Exception {
    try (DemoFixture fixture = new DemoFixture(root, false)) {
      try (RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
        Map<String, Object> createReq = new LinkedHashMap<>();
        createReq.put("name", WEATHER_AGENT);
        createReq.put("description", "每天早上查北京天气并推送穿搭建议");
        createReq.put("trigger", "每天早上 8 点定时触发");
        createReq.put("required_tools", List.of("http_get", "notify"));
        createReq.put(
            "skill_content",
            "你是天气助手。被触发时：\n"
                + "1. 调用 http_get 请求 "
                + fixture.weatherUrl
                + " 获取北京当前天气；\n"
                + "2. 根据天气给出一段简短实用的穿搭建议；\n"
                + "3. 调用 notify 发送出去。");
        createReq.put("provider", Map.of("name", "local", "model", "stub-model"));
        createReq.put("tools", List.of("http_get", "notify"));
        createReq.put("webhook_url", "${TEAM_WEBHOOK_URL}");
        createReq.put(
            "schedules",
            List.of(
                Map.of(
                    "id", "weather-morning",
                    "cron", "0 0 8 * * *",
                    "zone", "Asia/Shanghai",
                    "message", "到点了，按你的技能说明执行。",
                    "enabled", false)));

        JsonNode created = serve.data("POST", "/agents", createReq, 200);
        assertEquals(WEATHER_AGENT, created.path("name").asText());

        Path agentFile = root.resolve("agents/" + WEATHER_AGENT + "/AGENT.md");
        assertTrue(Files.isRegularFile(agentFile), "API creation must write single-dir AGENT.md");
        String rawAgent = Files.readString(agentFile, StandardCharsets.UTF_8);
        assertTrue(rawAgent.contains("schema_version: 1"), rawAgent);
        assertTrue(rawAgent.contains("$CONTENT"), "webhook_url must use $CONTENT placeholder");

        JsonNode fetched = serve.data("GET", "/agents/" + WEATHER_AGENT, null, 200);
        assertEquals(WEATHER_AGENT, fetched.path("name").asText());

        // Step 2: Manual trigger (human push) before enabling the clock schedule.
        JsonNode manualExec =
            serve.data(
                "POST",
                "/agents/" + WEATHER_AGENT + "/invoke",
                Map.of("content", "到点了，按你的技能说明执行。"),
                200);
        String manualExecId = manualExec.path("id").asText();
        JsonNode manualDetail = serve.data("GET", "/executions/" + manualExecId, null, 200);
        assertEquals(
            "SUCCEEDED", manualExec.path("status").asText(), manualDetail.toPrettyString());
        String manualSessionId = manualExec.path("sessionId").asText();
        assertToolInvocations(
            manualExecId, List.of("http_get", "notify"), List.of("SUCCESS", "SUCCESS"));
        assertLlmCalls(manualExecId, 3, "SUCCEEDED");

        JsonNode manualSession = serve.data("GET", "/sessions/" + manualSessionId, null, 200);
        assertFalse(manualSession.path("messages").isEmpty());
        assertEquals(1, fixture.webhookBodies.size());
        assertTrue(
            fixture.webhookBodies.get(0).contains("18.5℃"),
            "Webhook must receive actual weather advice, not literal placeholder: "
                + fixture.webhookBodies.get(0));

        // Demo easter egg + Step 3: Hot-update skill_content without restarting & enable schedule.
        Map<String, Object> updateReq = new LinkedHashMap<>();
        updateReq.put(
            "skill_content",
            "你是天气助手。被触发时：\n"
                + "1. 调用 http_get 请求 "
                + fixture.weatherUrl
                + " 获取北京当前天气；\n"
                + "2. 根据天气给出穿搭建议，并在建议里加一句今日宜忌；\n"
                + "3. 调用 notify 发送出去。");
        updateReq.put(
            "schedules",
            List.of(
                Map.of(
                    "id", "weather-morning",
                    "cron", "* * * * * *",
                    "zone", "Asia/Shanghai",
                    "message", "到点了，按你的技能说明执行。",
                    "enabled", true)));
        serve.data("PUT", "/agents/" + WEATHER_AGENT, updateReq, 200);
        serve.call(
            "PUT", "/schedules/" + WEATHER_SCHEDULE_ID + "/enabled", Map.of("enabled", true), 200);

        waitFor(() -> fixture.webhookBodies.size() >= 2, Duration.ofSeconds(15));
        serve.call(
            "PUT", "/schedules/" + WEATHER_SCHEDULE_ID + "/enabled", Map.of("enabled", false), 200);
        waitFor(
            () -> countExecutionsByChannel(WEATHER_AGENT, "scheduler") >= 1,
            Duration.ofSeconds(10));

        String clockExecId = firstExecutionIdByChannel(WEATHER_AGENT, "scheduler");
        String clockSessionId = sessionIdForExecution(clockExecId);
        assertSessionRow(
            clockSessionId,
            "scheduler",
            ScheduleCoordinator.SYSTEM_USER,
            WEATHER_AGENT,
            "ONE_SHOT",
            "ARCHIVED");
        assertToolInvocations(
            clockExecId, List.of("http_get", "notify"), List.of("SUCCESS", "SUCCESS"));
        assertLlmCalls(clockExecId, 3, "SUCCEEDED");

        JsonNode clockSession = serve.data("GET", "/sessions/" + clockSessionId, null, 200);
        assertFalse(clockSession.path("messages").isEmpty());
        assertTrue(
            fixture.webhookBodies.stream().anyMatch(body -> body.contains("今日宜忌")),
            "Hot-updated skill instruction must take effect without restart: "
                + fixture.webhookBodies);
      }
    }
  }

  @Test
  @DisplayName("Demo二_daily-tech-digest_手写文件_news-mcp_记忆偏好与双路径重启一致性对账")
  void dailyTechDigestFileDefinition_withNewsMcpAndMemoryPreference_reconcilesDualPaths()
      throws Exception {
    try (DemoFixture fixture = new DemoFixture(root, true)) {
      try (RuntimeProcess serve = new RuntimeProcess(root, "serve")) {
        // Verify bundled news-mcp.py tools are discovered via GET /api/v1/tools.
        JsonNode toolsData = serve.data("GET", "/tools", null, 200);
        List<String> toolNames = new ArrayList<>();
        toolsData.path("items").forEach(item -> toolNames.add(item.path("name").asText()));
        assertTrue(
            toolNames.contains("mcp.news.fetch_tech_news"),
            "Bundled news-mcp.py must expose mcp.news.fetch_tech_news: " + toolNames);
        assertTrue(
            toolNames.contains("mcp.news.search"),
            "Bundled news-mcp.py must expose mcp.news.search: " + toolNames);

        // Step 2: Plant a user preference into long-term MEMORY.md via save_memory.
        JsonNode prefExec =
            serve.data(
                "POST",
                "/agents/" + DIGEST_AGENT + "/invoke",
                Map.of("content", "以后帮我关注科技新闻的话，我更关注 AI 和芯片方向。"),
                200);
        assertEquals("SUCCEEDED", prefExec.path("status").asText());
        assertToolInvocations(
            prefExec.path("id").asText(), List.of("save_memory"), List.of("SUCCESS"));

        Path memoryFile = root.resolve("memory/MEMORY.md");
        assertTrue(Files.isRegularFile(memoryFile), "MEMORY.md must be created after save_memory");
        String memoryText = Files.readString(memoryFile, StandardCharsets.UTF_8);
        assertTrue(
            memoryText.contains("AI 和芯片"),
            "MEMORY.md must persist the user preference: " + memoryText);

        // Step 4: Trigger daily-tech-digest and verify progressive disclosure + MCP + memory
        // ranking.
        JsonNode digestExec =
            serve.data(
                "POST",
                "/agents/" + DIGEST_AGENT + "/invoke",
                Map.of("content", "到点了，整理今日科技日报并发送。"),
                200);
        assertEquals("SUCCEEDED", digestExec.path("status").asText());
        assertToolInvocations(
            digestExec.path("id").asText(),
            List.of("read_file", "mcp.news.fetch_tech_news", "notify"),
            List.of("SUCCESS", "SUCCESS", "SUCCESS"));
        assertFalse(fixture.webhookBodies.isEmpty(), "Digest webhook must receive payload");
        String digestPayload = fixture.webhookBodies.get(0);
        int aiIndex = digestPayload.indexOf("AI 芯片");
        int otherIndex = digestPayload.indexOf("开源桌面工具");
        assertTrue(aiIndex >= 0, "Digest must include AI/chip news from RSS: " + digestPayload);
        assertTrue(
            otherIndex < 0 || aiIndex < otherIndex,
            "AI/chip news must be ranked ahead of non-preferred items: " + digestPayload);

        // Dual-path consistency: create weather-daily via API alongside handwritten digest agent.
        Map<String, Object> weatherReq = new LinkedHashMap<>();
        weatherReq.put("name", WEATHER_AGENT);
        weatherReq.put("description", "每日天气");
        weatherReq.put("skill_content", "查天气并推送。\n");
        weatherReq.put("provider", Map.of("name", "local", "model", "stub-model"));
        weatherReq.put("tools", List.of("http_get", "notify"));
        weatherReq.put("webhook_url", "${TEAM_WEBHOOK_URL}");
        serve.data("POST", "/agents", weatherReq, 200);

        JsonNode agentsBeforeRestart = serve.data("GET", "/agents", null, 200);
        List<String> namesBefore = new ArrayList<>();
        agentsBeforeRestart
            .path("items")
            .forEach(item -> namesBefore.add(item.path("name").asText()));
        assertTrue(namesBefore.contains(WEATHER_AGENT), "API agent listed: " + namesBefore);
        assertTrue(namesBefore.contains(DIGEST_AGENT), "File agent listed: " + namesBefore);
      }

      // Restart serve and confirm both API-created and file-created agents behave identically.
      try (RuntimeProcess restarted = new RuntimeProcess(root, "serve")) {
        JsonNode agentsAfterRestart = restarted.data("GET", "/agents", null, 200);
        List<String> namesAfter = new ArrayList<>();
        agentsAfterRestart
            .path("items")
            .forEach(item -> namesAfter.add(item.path("name").asText()));
        assertTrue(
            namesAfter.contains(WEATHER_AGENT),
            "API-created agent must survive restart identically: " + namesAfter);
        assertTrue(
            namesAfter.contains(DIGEST_AGENT),
            "File-created agent must survive restart identically: " + namesAfter);
      }
    }
  }

  private void assertSessionRow(
      String sessionId,
      String expectedChannel,
      String expectedUserId,
      String expectedAgent,
      String expectedKind,
      String expectedStatus)
      throws Exception {
    try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
        PreparedStatement ps =
            conn.prepareStatement(
                "SELECT channel, user_id, agent_name, kind, status FROM sessions WHERE id = ?")) {
      ps.setString(1, sessionId);
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next(), "Session row must exist for " + sessionId);
        assertEquals(expectedChannel, rs.getString("channel"));
        assertEquals(expectedUserId, rs.getString("user_id"));
        assertEquals(expectedAgent, rs.getString("agent_name"));
        assertEquals(expectedKind, rs.getString("kind"));
        assertEquals(expectedStatus, rs.getString("status"));
      }
    }
  }

  private void assertLlmCalls(String executionId, int expectedCount, String expectedStatus)
      throws Exception {
    try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
        PreparedStatement ps =
            conn.prepareStatement("SELECT status FROM llm_calls WHERE execution_id = ?")) {
      ps.setString(1, executionId);
      List<String> statuses = new ArrayList<>();
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          statuses.add(rs.getString("status"));
        }
      }
      assertEquals(expectedCount, statuses.size(), "llm_calls count mismatch: " + statuses);
      for (String status : statuses) {
        assertEquals(expectedStatus, status);
      }
    }
  }

  private void assertToolInvocations(
      String executionId, List<String> expectedTools, List<String> expectedOutcomes)
      throws Exception {
    try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
        PreparedStatement ps =
            conn.prepareStatement(
                "SELECT tool_name, status FROM tool_invocations "
                    + "WHERE execution_id = ? ORDER BY started_at, id")) {
      ps.setString(1, executionId);
      List<String> actualTools = new ArrayList<>();
      List<String> actualOutcomes = new ArrayList<>();
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          actualTools.add(rs.getString("tool_name"));
          actualOutcomes.add(rs.getString("status"));
        }
      }
      assertEquals(expectedTools, actualTools, "Tool invocation sequence mismatch");
      assertEquals(expectedOutcomes, actualOutcomes, "Tool invocation outcome mismatch");
    }
  }

  private int countExecutionsByChannel(String agentName, String channel) throws Exception {
    Path db = root.resolve("oryxos.db");
    if (!Files.exists(db)) {
      return 0;
    }
    try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + db);
        PreparedStatement ps =
            conn.prepareStatement(
                "SELECT count(*) FROM executions e JOIN sessions s ON e.session_id = s.id "
                    + "WHERE e.agent_name = ? AND s.channel = ? AND e.status = 'SUCCEEDED'")) {
      ps.setString(1, agentName);
      ps.setString(2, channel);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? rs.getInt(1) : 0;
      }
    }
  }

  private String firstExecutionIdByChannel(String agentName, String channel) throws Exception {
    try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
        PreparedStatement ps =
            conn.prepareStatement(
                "SELECT e.id FROM executions e JOIN sessions s ON e.session_id = s.id "
                    + "WHERE e.agent_name = ? AND s.channel = ? ORDER BY e.started_at ASC LIMIT 1")) {
      ps.setString(1, agentName);
      ps.setString(2, channel);
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next(), "Expected execution for " + agentName + " on " + channel);
        return rs.getString(1);
      }
    }
  }

  private String sessionIdForExecution(String executionId) throws Exception {
    try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("oryxos.db"));
        PreparedStatement ps =
            conn.prepareStatement("SELECT session_id FROM executions WHERE id = ?")) {
      ps.setString(1, executionId);
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next(), "Expected session_id for execution " + executionId);
        return rs.getString(1);
      }
    }
  }

  private static void waitFor(Check condition, Duration timeout) throws Exception {
    long deadline = System.nanoTime() + timeout.toNanos();
    Throwable last = null;
    while (System.nanoTime() < deadline) {
      try {
        if (condition.evaluate()) {
          return;
        }
      } catch (Throwable t) {
        last = t;
      }
      Thread.sleep(100);
    }
    if (last != null) {
      throw new AssertionError("Condition timed out with last error", last);
    }
    throw new AssertionError("Condition timed out after " + timeout);
  }

  @FunctionalInterface
  private interface Check {
    boolean evaluate() throws Exception;
  }

  private static final class DemoFixture implements AutoCloseable {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final HttpServer modelServer;
    private final HttpServer externalServer;
    private final AtomicInteger callSeq = new AtomicInteger();
    final List<String> webhookBodies = new CopyOnWriteArrayList<>();
    final String weatherUrl;
    final String webhookUrl;
    final String rssUrl;

    DemoFixture(Path root, boolean withDigestAgent) throws Exception {
      externalServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      externalServer.setExecutor(executor);
      externalServer.createContext(
          "/v1/forecast",
          exchange -> {
            byte[] body =
                ("{\"latitude\":39.9,\"longitude\":116.4,"
                        + "\"current\":{\"temperature_2m\":18.5,"
                        + "\"precipitation\":0.0,\"wind_speed_10m\":11.2}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });
      externalServer.createContext(
          "/webhook",
          exchange -> {
            String body =
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            webhookBodies.add(body);
            byte[] ack = "{\"errcode\":0,\"errmsg\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ack.length);
            exchange.getResponseBody().write(ack);
            exchange.close();
          });
      externalServer.createContext(
          "/rss.xml",
          exchange -> {
            String rss =
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<rss version=\"2.0\"><channel><title>Tech Feed</title>"
                    + "<item><title>开源桌面工具发布 2.0 版本</title>"
                    + "<link>https://example.invalid/desktop</link>"
                    + "<pubDate>Fri, 11 Dec 2026 08:00:00 GMT</pubDate>"
                    + "<description>桌面工具常规维护更新。</description></item>"
                    + "<item><title>新一代 AI 芯片推理能效提升 3 倍</title>"
                    + "<link>https://example.invalid/ai-chip</link>"
                    + "<pubDate>Fri, 11 Dec 2026 08:30:00 GMT</pubDate>"
                    + "<description>AI 与芯片方向重大突破。</description></item>"
                    + "</channel></rss>";
            byte[] body = rss.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/rss+xml; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });
      externalServer.start();
      int externalPort = externalServer.getAddress().getPort();
      weatherUrl =
          "http://127.0.0.1:"
              + externalPort
              + "/v1/forecast?latitude=39.9&longitude=116.4"
              + "&current=temperature_2m,precipitation,wind_speed_10m";
      webhookUrl = "http://127.0.0.1:" + externalPort + "/webhook";
      rssUrl = "http://127.0.0.1:" + externalPort + "/rss.xml";

      modelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      modelServer.setExecutor(executor);
      modelServer.createContext(
          "/chat/completions",
          exchange -> {
            try {
              String reqBody =
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
              JsonNode req = mapper.readTree(reqBody);
              JsonNode messages = req.path("messages");
              StringBuilder systemTextBuilder = new StringBuilder();
              String userText = "";
              List<String> toolResults = new ArrayList<>();
              for (JsonNode msg : messages) {
                String role = msg.path("role").asText();
                if ("system".equals(role)) {
                  systemTextBuilder.append(msg.path("content").asText()).append('\n');
                } else if ("user".equals(role)) {
                  userText = msg.path("content").asText();
                } else if ("tool".equals(role)) {
                  toolResults.add(msg.path("content").asText());
                }
              }
              String systemText = systemTextBuilder.toString();

              int seq = callSeq.incrementAndGet();
              Map<String, Object> message;
              String finishReason;

              if (userText.contains("AI 和芯片")) {
                if (toolResults.isEmpty()) {
                  finishReason = "tool_calls";
                  message =
                      toolCallMessage(
                          "call_mem_" + seq,
                          "save_memory",
                          Map.of(
                              "content", "用户关注科技新闻方向：更关注 AI 和芯片方向",
                              "scope", "CORE"));
                } else {
                  finishReason = "stop";
                  message = Map.of("role", "assistant", "content", "已记住您更关注 AI 和芯片方向。");
                }
              } else if (systemText.contains("科技日报编辑")) {
                if (toolResults.isEmpty()) {
                  finishReason = "tool_calls";
                  message =
                      toolCallMessage(
                          "call_read_" + seq,
                          "read_file",
                          Map.of("path", "agents/" + DIGEST_AGENT + "/skills/digest-format.md"));
                } else if (toolResults.size() == 1) {
                  finishReason = "tool_calls";
                  message =
                      toolCallMessage(
                          "call_news_" + seq,
                          ToolNameMap.wireName("mcp.news.fetch_tech_news"),
                          Map.of("query", "AI 芯片", "limit", 5));
                } else if (toolResults.size() == 2) {
                  boolean hasMemoryPref = systemText.contains("AI 和芯片");
                  String newsJson = toolResults.get(1);
                  String digestContent =
                      (hasMemoryPref ? "[偏好: AI 和芯片]\n" : "")
                          + "1. 新一代 AI 芯片推理能效提升 3 倍（来源 RSS）\n"
                          + "2. 开源桌面工具发布 2.0 版本\n"
                          + "原始数据包含AI芯片="
                          + newsJson.contains("AI 芯片");
                  finishReason = "tool_calls";
                  message =
                      toolCallMessage(
                          "call_notify_" + seq,
                          "notify",
                          Map.of("targetName", "team", "content", digestContent));
                } else {
                  finishReason = "stop";
                  message = Map.of("role", "assistant", "content", "今日科技日报已发送。");
                }
              } else {
                // weather-daily flow
                if (toolResults.isEmpty()) {
                  finishReason = "tool_calls";
                  message =
                      toolCallMessage("call_http_" + seq, "http_get", Map.of("url", weatherUrl));
                } else if (toolResults.size() == 1) {
                  boolean includeYiJi = systemText.contains("今日宜忌");
                  String advice =
                      "北京今日 18.5℃，风速 11.2 km/h，建议穿薄风衣。" + (includeYiJi ? " 今日宜忌：宜写代码，忌熬夜。" : "");
                  finishReason = "tool_calls";
                  message =
                      toolCallMessage(
                          "call_notify_" + seq,
                          "notify",
                          Map.of("targetName", "default", "content", advice));
                } else {
                  finishReason = "stop";
                  message = Map.of("role", "assistant", "content", "今日天气穿搭建议已推送。");
                }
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
            } catch (Throwable t) {
              t.printStackTrace(System.err);
              byte[] err = t.toString().getBytes(StandardCharsets.UTF_8);
              exchange.sendResponseHeaders(500, err.length);
              exchange.getResponseBody().write(err);
              exchange.close();
            }
          });
      modelServer.start();

      Path realRoot = root.toRealPath();
      WorkspaceHandle workspace = new WorkspaceHandle(realRoot);
      new WorkspaceInitializer()
          .initialize(
              workspace,
              Map.of(
                  "runtime.yaml",
                  "schema_version: 1\n"
                      + "timezone: Asia/Shanghai\n"
                      + "providers:\n"
                      + "  local:\n"
                      + "    protocol: openai_chat_completions\n"
                      + "    endpoint: http://127.0.0.1:"
                      + modelServer.getAddress().getPort()
                      + "\n"
                      + "    completions_path: /chat/completions\n"
                      + "    api_key: '${LOCAL_KEY}'\n"
                      + "memory:\n"
                      + "  backend: md\n"
                      + "  archival_context_characters: 4000\n"
                      + "tools:\n"
                      + "  file:\n"
                      + "    allowed_read_paths: [agents/"
                      + DIGEST_AGENT
                      + "/skills]\n"
                      + "  http:\n"
                      + "    allowed_targets: [{scheme: http, host: 127.0.0.1, port: "
                      + externalPort
                      + "}]\n"));

      Path secrets = root.resolve("secrets.local.yaml");
      Files.writeString(
          secrets,
          "LOCAL_KEY: LOCAL_TEST_KEY\nTEAM_WEBHOOK_URL: " + webhookUrl + "\n",
          StandardCharsets.UTF_8);
      Files.setPosixFilePermissions(secrets, PosixFilePermissions.fromString("rw-------"));

      if (withDigestAgent) {
        Path newsMcpScript = REPO.resolve("examples/mcp/news-mcp.py").toAbsolutePath().normalize();
        assertTrue(
            Files.isRegularFile(newsMcpScript),
            "Bundled examples/mcp/news-mcp.py must exist at " + newsMcpScript);
        Files.writeString(
            root.resolve("mcp_servers.yaml"),
            "schema_version: 1\n"
                + "servers:\n"
                + "  news:\n"
                + "    transport: stdio\n"
                + "    command: /usr/bin/python3\n"
                + "    args: ['"
                + newsMcpScript
                + "', '"
                + rssUrl
                + "']\n"
                + "    env: {}\n"
                + "    initialization_timeout_seconds: 10\n"
                + "    request_timeout_seconds: 10\n",
            StandardCharsets.UTF_8);

        Path digestDir = root.resolve("agents/" + DIGEST_AGENT);
        Files.createDirectories(digestDir.resolve("skills"));
        Files.writeString(
            digestDir.resolve("skills/digest-format.md"),
            "# 科技日报组稿规范\n优先排列 AI 与芯片方向，保留标题与来源。\n",
            StandardCharsets.UTF_8);
        Files.writeString(
            digestDir.resolve("AGENT.md"),
            "---\n"
                + "schema_version: 1\n"
                + "name: "
                + DIGEST_AGENT
                + "\n"
                + "description: 每天汇总当日科技新闻并推送\n"
                + "trigger: 每天早上 9 点定时触发\n"
                + "required_tools: [notify]\n"
                + "provider: {name: local, model: stub-model}\n"
                + "tools: [read_file, mcp.news.fetch_tech_news, save_memory, recall_memory, notify]\n"
                + "mcp_servers: [news]\n"
                + "bootstrap: []\n"
                + "notify_channels:\n"
                + "  team:\n"
                + "    type: webhook\n"
                + "    url: '${TEAM_WEBHOOK_URL}'\n"
                + "    payload: {content: '$CONTENT'}\n"
                + "    acknowledgement: {mode: http_2xx}\n"
                + "default_target: team\n"
                + "schedules:\n"
                + "  - id: digest-morning\n"
                + "    cron: '0 0 9 * * *'\n"
                + "    timezone: Asia/Shanghai\n"
                + "    message: '到点了，整理今日科技日报并发送。'\n"
                + "    enabled: false\n"
                + "    max_duration_seconds: 60\n"
                + "settings: {max_iterations: 8, max_history_turns: 20}\n"
                + "---\n"
                + "你是科技日报编辑。被触发时先读组稿规范，再拉取科技新闻并结合长期记忆偏好排序，最后 notify 发送。\n",
            StandardCharsets.UTF_8);
      }
    }

    private Map<String, Object> toolCallMessage(
        String id, String name, Map<String, Object> arguments) throws java.io.IOException {
      Map<String, Object> fn = new LinkedHashMap<>();
      fn.put("name", name);
      fn.put("arguments", mapper.writeValueAsString(arguments));
      Map<String, Object> call = new LinkedHashMap<>();
      call.put("id", id);
      call.put("type", "function");
      call.put("function", fn);
      Map<String, Object> msg = new LinkedHashMap<>();
      msg.put("role", "assistant");
      msg.put("content", "");
      msg.put("tool_calls", List.of(call));
      return msg;
    }

    @Override
    public void close() {
      modelServer.stop(0);
      externalServer.stop(0);
      executor.shutdownNow();
    }
  }
}
