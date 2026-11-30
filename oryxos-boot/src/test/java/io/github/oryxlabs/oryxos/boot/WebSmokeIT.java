package io.github.oryxlabs.oryxos.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.oryxlabs.oryxos.boot.config.StorageLifecycle;
import io.github.oryxlabs.oryxos.core.runtime.RuntimeGate;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceInitializer;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceResolver;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Real Spring Boot web context smoke test: verifies bean wiring and SQLite without real LLMs. */
@Tag("us5-http-api")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WebSmokeIT {

  private static final WorkspaceHandle WORKSPACE = temporaryWorkspace();
  private static final ObjectMapper JSON = new ObjectMapper();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("oryxos.root", () -> WORKSPACE.root().toString());
  }

  private static WorkspaceHandle temporaryWorkspace() {
    try {
      WorkspaceHandle workspace =
          WorkspaceResolver.resolve(Files.createTempDirectory("oryxos-web-smoke-").toString());
      new WorkspaceInitializer()
          .initialize(workspace, Map.of("runtime.yaml", "schema_version: 1\nproviders: {}\n"));
      return workspace;
    } catch (Exception error) {
      throw new IllegalStateException("Failed to initialize smoke workspace", error);
    }
  }

  @Autowired private StorageLifecycle storage;

  @Autowired private RuntimeGate gate;

  @Autowired private Environment environment;

  @LocalServerPort private int port;

  @Test
  @DisplayName("真实上下文冒烟_核心查询端点与SQLite持久化装配可达")
  void coreReadEndpointsAndJpaWiring_reachableWithoutExternalModel() throws Exception {
    assertTrue(port > 0);
    assertTrue(storage.availability().available(), "SQLite/JPA storage must be wired and ready");
    assertTrue(Files.exists(WORKSPACE.database()), "Workspace SQLite database must exist");
    assertEquals(RuntimeGate.State.READY, gate.state(), "Clean runtime gate must start READY");
    assertTrue(
        Boolean.parseBoolean(environment.getProperty("spring.threads.virtual.enabled")),
        "Java 21 virtual threads must be enabled for Web Service");

    String base = "http://127.0.0.1:" + port;
    try (HttpClient client = HttpClient.newHttpClient()) {
      HttpResponse<String> health = get(client, base + "/api/v1/health");
      assertEquals(200, health.statusCode());
      JsonNode healthBody = JSON.readTree(health.body());
      assertEquals("OK", healthBody.path("code").asText());
      assertTrue(healthBody.path("data").path("ready").asBoolean());

      HttpResponse<String> info = get(client, base + "/api/v1/info");
      assertEquals(200, info.statusCode());
      JsonNode infoBody = JSON.readTree(info.body());
      assertEquals("OK", infoBody.path("code").asText());
      assertFalse(infoBody.path("data").path("workspaceId").asText().isBlank());

      HttpResponse<String> profiles = get(client, base + "/api/v1/profiles");
      assertEquals(200, profiles.statusCode());
      JsonNode profilesBody = JSON.readTree(profiles.body());
      assertEquals("OK", profilesBody.path("code").asText());
      assertTrue(profilesBody.path("data").path("items").isArray());

      HttpResponse<String> tools = get(client, base + "/api/v1/tools");
      assertEquals(200, tools.statusCode());
      JsonNode toolsBody = JSON.readTree(tools.body());
      assertEquals("OK", toolsBody.path("code").asText());
      assertTrue(toolsBody.path("data").path("items").isArray());
      assertTrue(toolsBody.path("data").path("items").size() > 0, "Built-in tools must be wired");
    }
  }

  @Test
  @DisplayName("真实上下文冒烟_管理台静态入口与OpenAPI文档可达")
  void adminConsoleAndOpenApiDocs_servedByRealWebContext() throws Exception {
    String base = "http://127.0.0.1:" + port;
    try (HttpClient client =
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()) {
      HttpResponse<String> adminRedirect = get(client, base + "/admin");
      assertEquals(302, adminRedirect.statusCode());
      assertEquals(base + "/admin/", adminRedirect.headers().firstValue("location").orElse(""));

      HttpResponse<String> adminPage = get(client, base + "/admin/");
      assertEquals(200, adminPage.statusCode());
      assertTrue(
          adminPage.headers().firstValue("content-type").orElse("").contains("text/html"),
          "Admin console must be served as HTML");
      assertTrue(adminPage.body().contains("运行控制台"));

      HttpResponse<String> openApi = get(client, base + "/v3/api-docs");
      assertEquals(200, openApi.statusCode());
      JsonNode doc = JSON.readTree(openApi.body());
      assertEquals("3.0.3", doc.path("openapi").asText());
      assertTrue(doc.path("paths").has("/api/v1/health"));
      assertTrue(doc.path("paths").has("/api/v1/profiles"));
      assertTrue(doc.path("paths").has("/api/v1/tools"));
    }
  }

  private static HttpResponse<String> get(HttpClient client, String url) throws Exception {
    return client.send(
        HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }
}
