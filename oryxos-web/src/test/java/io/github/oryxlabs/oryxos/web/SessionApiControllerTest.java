package io.github.oryxlabs.oryxos.web;

import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.oryxlabs.oryxos.core.agent.AgentService;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.execution.Execution;
import io.github.oryxlabs.oryxos.core.execution.ProcessRequest;
import io.github.oryxlabs.oryxos.core.model.ToolNameMap;
import io.github.oryxlabs.oryxos.web.api.WebRuntimePort;
import io.github.oryxlabs.oryxos.web.controller.SessionController;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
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
@WebMvcTest(controllers = SessionController.class)
@ContextConfiguration(classes = WebMvcSliceConfig.class)
@Import(SessionController.class)
class SessionApiControllerTest {

  private static final String USER_HEADER = "X-Oryx-User-Id";

  @Autowired private MockMvc mockMvc;

  @Autowired private ObjectMapper json;

  @MockitoBean private WebRuntimePort runtime;

  @Test
  @DisplayName("发送消息超过32KB_被拒绝且不进入底层引擎")
  void sendMessage_exceeding32KbUtf8_rejectedWithoutDelegating() throws Exception {
    UUID sessionId = UUID.randomUUID();
    // 10922 * 3 + 3 = 32769 UTF-8 bytes (> 32768 limit) while Java char count is only 10923.
    String oversizedUtf8 = "中".repeat(10923);
    assertEquals(32769, oversizedUtf8.getBytes(StandardCharsets.UTF_8).length);
    String body = json.writeValueAsString(Map.of("content", oversizedUtf8));

    mockMvc
        .perform(
            post("/api/v1/sessions/{id}/messages", sessionId)
                .header(USER_HEADER, "operator")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(jsonPath("$.code").value("MESSAGE_TOO_LARGE"))
        .andExpect(jsonPath("$.message").value("Content exceeds 32768 UTF-8 bytes"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()));

    verifyNoInteractions(runtime);
  }

  @Test
  @DisplayName("发送消息空白或非法参数_返回400且不进入底层引擎")
  void sendMessage_blankOrInvalidInput_returns400WithoutDelegating() throws Exception {
    UUID sessionId = UUID.randomUUID();

    // Blank message content
    mockMvc
        .perform(
            post("/api/v1/sessions/{id}/messages", sessionId)
                .header(USER_HEADER, "operator")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"   \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()));

    // Invalid UUID path variable
    mockMvc
        .perform(
            post("/api/v1/sessions/{id}/messages", "not-a-uuid")
                .header(USER_HEADER, "operator")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"hello\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

    // Missing required operator header
    mockMvc
        .perform(
            post("/api/v1/sessions/{id}/messages", sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"hello\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

    verifyNoInteractions(runtime);
  }

  @Test
  @DisplayName("发送消息目标会话不存在_返回404统一信封")
  void sendMessage_sessionNotFound_returns404() throws Exception {
    UUID missingSessionId = UUID.randomUUID();
    when(runtime.message(
            eq(missingSessionId), eq("operator"), eq("hello"), any(), anyLong(), any()))
        .thenThrow(new OryxError("NOT_FOUND", "Session does not exist"));

    MvcResult mvcResult =
        mockMvc
            .perform(
                post("/api/v1/sessions/{id}/messages", missingSessionId)
                    .header(USER_HEADER, "operator")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"content\":\"hello\"}"))
            .andExpect(request().asyncStarted())
            .andReturn();

    WebMvcSliceConfig.awaitAsyncCompletion(mvcResult);

    assertEquals(404, mvcResult.getResponse().getStatus());
    JsonNode envelope =
        json.readTree(mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8));
    assertEquals("NOT_FOUND", envelope.path("code").asText());
    assertEquals("Session does not exist", envelope.path("message").asText());
    assertFalse(envelope.path("timestamp").asText().isBlank());
    assertFalse(envelope.path("traceId").asText().isBlank());
    assertEquals("NOT_FOUND", envelope.path("data").path("code").asText());

    verify(runtime, times(1))
        .message(eq(missingSessionId), eq("operator"), eq("hello"), any(), anyLong(), any());
  }

  @Test
  @DisplayName("正常发送消息_底层引擎恰被调用一次")
  void sendMessage_validRequest_delegatesExactlyOnce() throws Exception {
    UUID sessionId = UUID.randomUUID();
    UUID executionId = UUID.randomUUID();
    String exactMaxContent = "a".repeat(32768);
    assertEquals(32768, exactMaxContent.getBytes(StandardCharsets.UTF_8).length);

    Execution.Snapshot snapshot =
        new Execution.Snapshot(
            executionId,
            sessionId,
            UUID.randomUUID(),
            "weather-daily",
            "http",
            "operator",
            ProcessRequest.Trigger.MANUAL,
            null,
            "rev-1",
            Instant.now().minusSeconds(1),
            Instant.now(),
            Instant.now().plusSeconds(59),
            Execution.Status.SUCCEEDED,
            "FINAL_REPLY",
            Execution.RecordingStatus.COMPLETE,
            1,
            "北京今天晴，22度。",
            null,
            false,
            false,
            ZoneId.of("Asia/Shanghai"),
            new ToolNameMap(List.of()));
    AgentService.Handle handle = mock(AgentService.Handle.class);
    when(handle.await()).thenReturn(snapshot);
    when(handle.awaitSettled()).thenReturn(snapshot);
    when(runtime.message(
            eq(sessionId), eq("operator"), eq(exactMaxContent), any(), anyLong(), any()))
        .thenReturn(handle);

    String body = json.writeValueAsString(Map.of("content", exactMaxContent));
    MvcResult mvcResult =
        mockMvc
            .perform(
                post("/api/v1/sessions/{id}/messages", sessionId)
                    .header(USER_HEADER, "operator")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(request().asyncStarted())
            .andReturn();

    WebMvcSliceConfig.awaitAsyncCompletion(mvcResult);

    assertEquals(200, mvcResult.getResponse().getStatus());
    JsonNode envelope =
        json.readTree(mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8));
    assertEquals("OK", envelope.path("code").asText());
    assertEquals("OK", envelope.path("message").asText());
    assertEquals(executionId.toString(), envelope.path("data").path("id").asText());
    assertEquals("北京今天晴，22度。", envelope.path("data").path("content").asText());
    assertTrue(envelope.hasNonNull("timestamp"));
    assertTrue(envelope.hasNonNull("traceId"));

    verify(runtime, times(1))
        .message(eq(sessionId), eq("operator"), eq(exactMaxContent), any(), anyLong(), any());
  }

  @Test
  @DisplayName("查询会话历史超过100条上限_返回400且不查库")
  void getHistory_limitExceeding100_returns400WithoutDelegating() throws Exception {
    UUID sessionId = UUID.randomUUID();

    mockMvc
        .perform(get("/api/v1/sessions/{id}", sessionId).param("limit", "101"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()));

    mockMvc
        .perform(get("/api/v1/sessions/{id}", sessionId).param("limit", "0"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

    verifyNoInteractions(runtime);
  }
}
