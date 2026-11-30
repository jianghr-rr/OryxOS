package io.github.oryxlabs.oryxos.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.security.Redactor;
import io.github.oryxlabs.oryxos.web.api.WebRuntimePort;
import io.github.oryxlabs.oryxos.web.controller.CapabilityController;
import io.github.oryxlabs.oryxos.web.controller.SessionController;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@Tag("us5-http-api")
@WebMvcTest(controllers = {SessionController.class, CapabilityController.class})
@ContextConfiguration(classes = WebMvcSliceConfig.class)
@Import({SessionController.class, CapabilityController.class})
class GlobalExceptionHandlerTest {

  private static final String USER_HEADER = "X-Oryx-User-Id";
  private static final String SAFE_INTERNAL_MESSAGE = "Request failed; inspect runtime diagnostics";

  @Autowired private MockMvc mockMvc;

  @Autowired private ObjectMapper json;

  @Autowired private Redactor redactor;

  @MockitoBean private WebRuntimePort runtime;

  @Test
  @DisplayName("内部异常细节_绝不能出现在500响应里")
  void internalExceptionDetails_mustNeverLeakIn500Response() throws Exception {
    UUID sessionId = UUID.randomUUID();
    String leakedDetail = "jdbc:sqlite:/data/oryxos.db connect failed";

    // Path 1: Async session message dispatch throwing an unchecked internal exception.
    when(runtime.message(eq(sessionId), eq("operator"), eq("ping"), any(), anyLong(), any()))
        .thenThrow(new IllegalStateException(leakedDetail));

    MvcResult asyncResult =
        mockMvc
            .perform(
                post("/api/v1/sessions/{id}/messages", sessionId)
                    .header(USER_HEADER, "operator")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"content\":\"ping\"}"))
            .andExpect(request().asyncStarted())
            .andReturn();

    WebMvcSliceConfig.awaitAsyncCompletion(asyncResult);

    assertEquals(500, asyncResult.getResponse().getStatus());
    String asyncBody = asyncResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
    JsonNode asyncEnvelope = json.readTree(asyncBody);
    assertEquals("INTERNAL_ERROR", asyncEnvelope.path("code").asText());
    assertEquals(SAFE_INTERNAL_MESSAGE, asyncEnvelope.path("message").asText());
    assertEquals("INTERNAL_ERROR", asyncEnvelope.path("data").path("code").asText());
    assertFalse(asyncEnvelope.path("timestamp").asText().isBlank());
    assertFalse(asyncEnvelope.path("traceId").asText().isBlank());
    assertFalse(asyncBody.contains("jdbc:sqlite"), "Internal connection string leaked in 500 body");
    assertFalse(asyncBody.contains("oryxos.db"), "Internal database path leaked in 500 body");

    // Path 2: Synchronous @RestControllerAdvice fallback throwing an unchecked internal exception.
    when(runtime.profiles(anyInt(), any())).thenThrow(new IllegalStateException(leakedDetail));

    mockMvc
        .perform(get("/api/v1/profiles"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.message").value(SAFE_INTERNAL_MESSAGE))
        .andExpect(jsonPath("$.data.code").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()))
        .andExpect(content().string(not(containsString("jdbc:sqlite"))))
        .andExpect(content().string(not(containsString("oryxos.db"))));
  }

  @Test
  @DisplayName("各类约定异常映射到标准HTTP状态码与统一信封")
  void knownDomainErrors_mapToContractStatusAndEnvelope() throws Exception {
    assertMappedError("INVALID_INPUT", "Invalid input", 400, "INVALID_INPUT");
    assertMappedError("NOT_FOUND", "Session does not exist", 404, "NOT_FOUND");
    assertMappedError(
        "MESSAGE_TOO_LARGE", "Content exceeds 32768 UTF-8 bytes", 413, "MESSAGE_TOO_LARGE");
    assertMappedError(
        "PROVIDER_UNAVAILABLE", "Upstream provider down", 503, "PROVIDER_UNAVAILABLE");
    assertMappedError(
        "PROVIDER_REJECTED", "Upstream rejected request", 503, "PROVIDER_UNAVAILABLE");
    assertMappedError("DEADLINE", "Deadline reached", 504, "EXECUTION_TIMEOUT");
    assertMappedError("PROVIDER_TIMEOUT", "Provider timed out", 504, "EXECUTION_TIMEOUT");
    assertMappedError("RECORDING_FAILURE", "Audit write failed", 500, "STORAGE_UNAVAILABLE");
  }

  @Test
  @DisplayName("非法JSON请求体_统一返回400信封不暴露框架错误页")
  void malformedRequestBody_returns400InvalidInputEnvelope() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/sessions")
                .header(USER_HEADER, "operator")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{broken-json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
        .andExpect(jsonPath("$.message").value(notNullValue()))
        .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()))
        .andExpect(content().string(not(containsString("Whitelabel"))));
  }

  @Test
  @DisplayName("业务异常消息中的已登记敏感凭据_对外响应必须脱敏")
  void businessErrorContainingRegisteredSecret_isRedacted() throws Exception {
    String secretCanary = "sk-live-canary-9876543210-secret";
    redactor.register(secretCanary);
    when(runtime.profiles(anyInt(), any()))
        .thenThrow(
            new OryxError("PROVIDER_UNAVAILABLE", "Upstream failed with key " + secretCanary));

    mockMvc
        .perform(get("/api/v1/profiles"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("PROVIDER_UNAVAILABLE"))
        .andExpect(jsonPath("$.message").value(containsString("[REDACTED]")))
        .andExpect(content().string(not(containsString(secretCanary))));
  }

  private void assertMappedError(
      String sourceCode, String message, int expectedStatus, String expectedCode) throws Exception {
    doThrow(new OryxError(sourceCode, message)).when(runtime).profiles(anyInt(), any());

    mockMvc
        .perform(get("/api/v1/profiles"))
        .andExpect(status().is(expectedStatus))
        .andExpect(jsonPath("$.code").value(expectedCode))
        .andExpect(jsonPath("$.message").value(message))
        .andExpect(jsonPath("$.data.code").value(expectedCode))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()));
  }
}
