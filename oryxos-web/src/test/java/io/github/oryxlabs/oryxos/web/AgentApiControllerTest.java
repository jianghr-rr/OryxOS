package io.github.oryxlabs.oryxos.web;

import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.web.api.ContractDtos;
import io.github.oryxlabs.oryxos.web.api.WebRuntimePort;
import io.github.oryxlabs.oryxos.web.controller.AgentController;
import java.util.List;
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

@Tag("us5-http-api")
@WebMvcTest(controllers = AgentController.class)
@ContextConfiguration(classes = WebMvcSliceConfig.class)
@Import(AgentController.class)
class AgentApiControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private WebRuntimePort runtime;

  private static ContractDtos.AgentDetail sampleDetail(String name) {
    return new ContractDtos.AgentDetail(
        name,
        "每天早上向团队群问好",
        "每天早上定时触发",
        List.of("notify"),
        "你是团队的晨间助手。",
        "deepseek",
        "deepseek-chat",
        List.of("notify"),
        List.of(),
        List.of("default"),
        "${TEAM_WEBHOOK_URL}",
        "default",
        List.of(
            new ContractDtos.AgentScheduleView(
                "morning", "0 0 9 * * *", "Asia/Shanghai", "到点了，按你的技能说明执行。", true, 60)),
        5,
        10,
        true,
        null);
  }

  @Test
  @DisplayName("POST创建Agent_薄转发并返回统一成功信封_兼容课件snake_case请求体")
  void createAgent_validSnakeCaseRequest_returns200Envelope() throws Exception {
    when(runtime.createAgent(any(ContractDtos.CreateAgentInput.class)))
        .thenReturn(sampleDetail("daily-greeting"));

    String body =
        """
        {
          "name": "daily-greeting",
          "description": "每天早上向团队群问好",
          "trigger": "每天早上定时触发",
          "required_tools": ["notify"],
          "skill_content": "你是团队的晨间助手。",
          "provider": {"name": "deepseek", "model": "deepseek-chat"},
          "tools": ["notify"],
          "mcp_servers": [],
          "schedules": [{"id": "morning", "cron": "0 0 9 * * *", "zone": "Asia/Shanghai",
                         "message": "到点了，按你的技能说明执行。"}]
        }
        """;

    mockMvc
        .perform(post("/api/v1/agents").contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value("OK"))
        .andExpect(jsonPath("$.data.name").value("daily-greeting"))
        .andExpect(jsonPath("$.data.providerName").value("deepseek"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()));

    verify(runtime, times(1)).createAgent(any(ContractDtos.CreateAgentInput.class));
  }

  @Test
  @DisplayName("POST创建重名Agent_返回400统一错误信封")
  void createAgent_conflict_returns400ErrorEnvelope() throws Exception {
    when(runtime.createAgent(any(ContractDtos.CreateAgentInput.class)))
        .thenThrow(new OryxError("AGENT_ALREADY_EXISTS", "Agent already exists: daily-greeting"));

    mockMvc
        .perform(
            post("/api/v1/agents")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"daily-greeting\",\"skill_content\":\"hello\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("AGENT_ALREADY_EXISTS"))
        .andExpect(jsonPath("$.data.code").value("AGENT_ALREADY_EXISTS"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()));
  }

  @Test
  @DisplayName("GET列表与单查Agent_正常薄转发_不存在返回404统一错误信封")
  void listAndGetAgent_forwardsAndReturns404WhenMissing() throws Exception {
    when(runtime.listAgents(100, null))
        .thenReturn(
            new ContractDtos.AgentPage(
                List.of(
                    new ContractDtos.Agent(
                        "daily-greeting",
                        "每天早上向团队群问好",
                        "AVAILABLE",
                        "deepseek",
                        "deepseek-chat",
                        List.of("notify"),
                        List.of("default"),
                        List.of("morning"),
                        "cfg-1",
                        "body-1",
                        null)),
                null));
    when(runtime.getAgent("daily-greeting")).thenReturn(sampleDetail("daily-greeting"));
    when(runtime.getAgent("missing")).thenThrow(new OryxError("NOT_FOUND", "Agent does not exist"));

    mockMvc
        .perform(get("/api/v1/agents"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value("OK"))
        .andExpect(jsonPath("$.data.items[0].name").value("daily-greeting"));

    mockMvc
        .perform(get("/api/v1/agents/{name}", "daily-greeting"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value("OK"))
        .andExpect(jsonPath("$.data.skillContent").value("你是团队的晨间助手。"));

    mockMvc
        .perform(get("/api/v1/agents/{name}", "missing"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"))
        .andExpect(jsonPath("$.data.code").value("NOT_FOUND"))
        .andExpect(jsonPath("$.timestamp").value(notNullValue()))
        .andExpect(jsonPath("$.traceId").value(notNullValue()));
  }

  @Test
  @DisplayName("PUT更新与DELETE删除Agent_正常薄转发_不存在返回404统一错误信封")
  void updateAndDeleteAgent_forwardsAndReturns404WhenMissing() throws Exception {
    when(runtime.updateAgent(eq("daily-greeting"), any(ContractDtos.UpdateAgentInput.class)))
        .thenReturn(sampleDetail("daily-greeting"));
    when(runtime.deleteAgent("daily-greeting"))
        .thenReturn(new ContractDtos.AgentDeleted("daily-greeting", true));
    when(runtime.deleteAgent("missing"))
        .thenThrow(new OryxError("NOT_FOUND", "Agent does not exist: missing"));

    mockMvc
        .perform(
            put("/api/v1/agents/{name}", "daily-greeting")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\":\"新描述\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value("OK"))
        .andExpect(jsonPath("$.data.name").value("daily-greeting"));

    mockMvc
        .perform(delete("/api/v1/agents/{name}", "daily-greeting"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value("OK"))
        .andExpect(jsonPath("$.data.name").value("daily-greeting"))
        .andExpect(jsonPath("$.data.archived").value(true));

    mockMvc
        .perform(delete("/api/v1/agents/{name}", "missing"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"))
        .andExpect(jsonPath("$.data.code").value("NOT_FOUND"));

    verify(runtime, times(1))
        .updateAgent(eq("daily-greeting"), any(ContractDtos.UpdateAgentInput.class));
    verify(runtime, times(1)).deleteAgent("daily-greeting");
    verify(runtime, times(1)).deleteAgent("missing");
  }
}
