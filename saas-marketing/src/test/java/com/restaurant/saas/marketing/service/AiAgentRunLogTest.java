package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.LlmException;
import com.restaurant.saas.marketing.dto.AiDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 营销 Agent 执行记录落库（ai_agent_run）与历史接口测试：
 * 规则规划落库 + 列表/详情接口、LLM 工具循环落库、LLM 失败降级落库、详情不存在/未登录、轨迹字段完整性。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
@MockitoSettings(strictness = Strictness.LENIENT)
class AiAgentRunLogTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private AiMarketingAgentService agentService;
    @Autowired
    private AiAgentRunService runLogService;
    @Autowired
    private com.restaurant.saas.marketing.service.ai.MarketingAgentTools agentTools;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private LlmClient llmClient;
    @MockBean
    private MemberFeignClient memberFeignClient;

    @BeforeEach
    void setUp() {
        doReturn(false).when(llmClient).isLlmAvailable();
        doReturn("deepseek-chat").when(llmClient).modelName();
    }

    private UserContext ctx() {
        UserContext c = new UserContext();
        c.setTenantId(1L);
        c.setUserId(9001L);
        c.setDataScope("ALL");
        return c;
    }

    private AiDtos.AgentRunVO run(String goal) {
        AiDtos.AgentRunReq req = new AiDtos.AgentRunReq();
        req.setGoal(goal);
        return agentService.run(ctx(), req);
    }

    @Test
    @DisplayName("规则规划执行后落库 ai_agent_run：记录目标/来源/成功/步数/耗时/活动与轨迹 JSON，可查列表与详情")
    void ruleRunPersistedAndQueried() throws Exception {
        AiDtos.AgentRunVO vo = run("创建一个满100减20的活动并启用，明天开始，持续7天");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getRunId()).isNotNull();
        assertThat(vo.getSteps()).hasSizeGreaterThanOrEqualTo(5);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM ai_agent_run WHERE id = ?", vo.getRunId());
        assertThat(row.get("TENANT_ID")).isEqualTo(1L);
        assertThat(row.get("AGENT_TYPE")).isEqualTo("MARKETING");
        assertThat(((Number) row.get("USER_ID")).longValue()).isEqualTo(9001L);
        assertThat(row.get("GOAL")).isEqualTo("创建一个满100减20的活动并启用，明天开始，持续7天");
        assertThat(row.get("SOURCE")).isEqualTo("AGENT_RULE");
        assertThat(((Number) row.get("SUCCESS")).intValue()).isEqualTo(1);
        assertThat(((Number) row.get("STEP_COUNT")).intValue()).isEqualTo(vo.getSteps().size());
        assertThat(((Number) row.get("TOTAL_ELAPSED_MS")).longValue()).isGreaterThanOrEqualTo(0);
        assertThat(row.get("ACTIVITY_IDS")).isNotNull();
        assertThat(String.valueOf(row.get("ACTIVITY_IDS"))).contains(String.valueOf(vo.getActivityIds().get(0)));
        String stepsJson = String.valueOf(row.get("STEPS_JSON"));
        assertThat(stepsJson).contains("validate_activity_rule").contains("create_activity").contains("enable_activity");
        assertThat(String.valueOf(row.get("REPLY"))).contains("已完成");

        // 列表接口：只返回摘要（不含 steps）
        mockMvc.perform(get("/api/marketing/ai/agent/runs")
                        .param("pageNum", "1").param("pageSize", "10")
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").isNumber())
                .andExpect(jsonPath("$.data.list[0].id").value(vo.getRunId()))
                .andExpect(jsonPath("$.data.list[0].goal").value("创建一个满100减20的活动并启用，明天开始，持续7天"))
                .andExpect(jsonPath("$.data.list[0].source").value("AGENT_RULE"))
                .andExpect(jsonPath("$.data.list[0].success").value(true))
                .andExpect(jsonPath("$.data.list[0].stepCount").value(vo.getSteps().size()))
                .andExpect(jsonPath("$.data.list[0].steps").isEmpty());

        // 详情接口：返回完整轨迹
        mockMvc.perform(get("/api/marketing/ai/agent/runs/" + vo.getRunId())
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(vo.getRunId()))
                .andExpect(jsonPath("$.data.steps.length()").value(vo.getSteps().size()))
                .andExpect(jsonPath("$.data.steps[1].tool").value("validate_activity_rule"))
                .andExpect(jsonPath("$.data.steps[1].ok").value(true));

        // 租户隔离：其他租户查不到
        AiDtos.AgentRunHistoryVO another = new AiDtos.AgentRunHistoryVO();
        UserContext other = ctx();
        other.setTenantId(2L);
        BizException notFound = catchThrowableOfType(() -> runLogService.detail(other, vo.getRunId()), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(runLogService.page(other, 1, 10).getTotal()).isZero();
        assertThat(another).isNotNull();

        // 未登录 401
        mockMvc.perform(get("/api/marketing/ai/agent/runs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    @DisplayName("LLM 工具循环执行成功落库：source=AGENT_LLM，轨迹含模型思考与 create_activity 工具，活动落库")
    void llmRunPersisted() throws Exception {
        doReturn(true).when(llmClient).isLlmAvailable();
        String start = LocalDateTime.now().minusHours(1).format(DT);
        String end = LocalDateTime.now().plusDays(7).format(DT);
        String args = "{\"name\":\"AI大模型满减\",\"activityType\":\"ORDER_FULL_REDUCE\","
                + "\"ruleJson\":{\"thresholdAmount\":100,\"reduceAmount\":20},"
                + "\"startTime\":\"" + start + "\",\"endTime\":\"" + end + "\"}";
        doReturn(new LlmClient.ChatResult("先创建满100减20活动", Collections.singletonList(
                new LlmClient.ToolCall("call_m1", "create_activity", args))))
                .doReturn(new LlmClient.ChatResult("已创建活动「AI大模型满减」（草稿），可到活动页启用。", Collections.emptyList()))
                .when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        AiDtos.AgentRunVO vo = run("帮我建一个满100减20的活动");
        assertThat(vo.getSource()).isEqualTo("AGENT_LLM");
        assertThat(vo.getSourceLabel()).contains("大模型工具调用").contains("deepseek-chat");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getRunId()).isNotNull();
        assertThat(vo.getActivityIds()).hasSize(1);
        assertThat(vo.getSteps()).hasSize(2);
        assertThat(vo.getSteps().get(0).getThought()).contains("先创建满100减20活动");
        assertThat(vo.getSteps().get(1).getTool()).isEqualTo("create_activity");
        assertThat(vo.getSteps().get(1).getOk()).isTrue();
        assertThat(vo.getReply()).contains("AI大模型满减");

        // 活动确实创建
        Map<String, Object> act = jdbc.queryForMap("SELECT * FROM mkt_activity WHERE id = ?", vo.getActivityIds().get(0));
        assertThat(act.get("ACTIVITY_TYPE")).isEqualTo("ORDER_FULL_REDUCE");
        assertThat(act.get("STATUS")).isEqualTo("DRAFT");
        assertThat(act.get("NAME")).isEqualTo("AI大模型满减");

        // 执行记录落库为 AGENT_LLM 且轨迹完整
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM ai_agent_run WHERE id = ?", vo.getRunId());
        assertThat(row.get("SOURCE")).isEqualTo("AGENT_LLM");
        assertThat(((Number) row.get("SUCCESS")).intValue()).isEqualTo(1);
        assertThat(String.valueOf(row.get("STEPS_JSON"))).contains("先创建满100减20活动").contains("create_activity");
        assertThat(String.valueOf(row.get("ACTIVITY_IDS"))).contains(String.valueOf(vo.getActivityIds().get(0)));

        ArgumentCaptor<ArrayNode> cap = ArgumentCaptor.forClass(ArrayNode.class);
        verify(llmClient, times(2)).chatWithTools(anyString(), cap.capture(), any(ArrayNode.class));
        ArrayNode second = cap.getAllValues().get(1);
        assertThat(second.get(1).path("role").asText()).isEqualTo("assistant");
        assertThat(second.get(1).path("tool_calls").get(0).path("id").asText()).isEqualTo("call_m1");
        assertThat(second.get(2).path("role").asText()).isEqualTo("tool");
        assertThat(second.get(2).path("tool_call_id").asText()).isEqualTo("call_m1");
    }

    @Test
    @DisplayName("LLM 失败降级：无副作用时降级规则规划，落库 source=AGENT_RULE_FALLBACK 且成功完成")
    void llmFallbackPersisted() {
        doReturn(true).when(llmClient).isLlmAvailable();
        doThrow(new LlmException("AI 服务调用失败: timeout"))
                .when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));
        AiDtos.AgentRunVO vo = run("创建一个满100减20的活动并启用");
        assertThat(vo.getSource()).isEqualTo("AGENT_RULE_FALLBACK");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getReply()).startsWith("（大模型调用失败，已降级为内置多步规划）");
        assertThat(vo.getRunId()).isNotNull();
        assertThat(vo.getRuntimeRunId()).isNotBlank();
        assertThat(vo.getFallbackReason()).isEqualTo("LLM_FAILED");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM ai_agent_run WHERE id = ?", vo.getRunId());
        assertThat(row.get("SOURCE")).isEqualTo("AGENT_RULE_FALLBACK");
        assertThat(((Number) row.get("SUCCESS")).intValue()).isEqualTo(1);
        assertThat(String.valueOf(row.get("RUNTIME_RUN_ID"))).isEqualTo(vo.getRuntimeRunId());
        assertThat(String.valueOf(row.get("FALLBACK_REASON"))).isEqualTo("LLM_FAILED");
        assertThat(String.valueOf(row.get("STEPS_JSON"))).contains("create_activity");
    }

    @Test
    @DisplayName("运行时治理接入：模型调用在隔离线程执行、执行记录落 runtimeRunId/tokensUsed；同幂等键在途重复提交 40909")
    void runtimeGovernanceAndIdempotency() throws Exception {
        doReturn(true).when(llmClient).isLlmAvailable();
        List<String> threads = new java.util.concurrent.CopyOnWriteArrayList<>();
        doAnswer(inv -> {
            threads.add(Thread.currentThread().getName());
            return new LlmClient.ChatResult("已完成查询。", Collections.emptyList(), 321);
        }).when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        AiDtos.AgentRunVO vo = run("查看本月营销情况");
        assertThat(vo.getSource()).isEqualTo("AGENT_LLM");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(threads).isNotEmpty().allMatch(t -> t.startsWith("saas-agent-"));
        assertThat(vo.getRuntimeRunId()).isNotBlank();
        assertThat(vo.getTokensUsed()).isEqualTo(321);
        assertThat(vo.getFallbackReason()).isNullOrEmpty();

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM ai_agent_run WHERE id = ?", vo.getRunId());
        assertThat(String.valueOf(row.get("RUNTIME_RUN_ID"))).isEqualTo(vo.getRuntimeRunId());
        assertThat(((Number) row.get("TOKENS_USED")).intValue()).isEqualTo(321);
        assertThat(String.valueOf(row.get("FALLBACK_REASON"))).isEmpty();
        AiDtos.AgentRunHistoryVO detail = runLogService.detail(ctx(), vo.getRunId());
        assertThat(detail.getRuntimeRunId()).isEqualTo(vo.getRuntimeRunId());
        assertThat(detail.getTokensUsed()).isEqualTo(321);

        // 并发幂等：同租户 + 同幂等键在途重复提交被运行时拒绝（40909），首单完成后正常返回
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        doAnswer(inv -> {
            entered.countDown();
            release.await(3, java.util.concurrent.TimeUnit.SECONDS);
            return new LlmClient.ChatResult("幂等首单完成。", Collections.emptyList(), 10);
        }).when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        AiDtos.AgentRunReq req = new AiDtos.AgentRunReq();
        req.setGoal("幂等目标");
        req.setIdempotencyKey("idem-mkt-1");
        AiDtos.AgentRunReq dup = new AiDtos.AgentRunReq();
        dup.setGoal("幂等目标");
        dup.setIdempotencyKey("idem-mkt-1");
        java.util.concurrent.ExecutorService caller = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<AiDtos.AgentRunVO> first = caller.submit(() -> agentService.run(ctx(), req));
            assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            BizException e = catchThrowableOfType(() -> agentService.run(ctx(), dup), BizException.class);
            assertThat(e.getCode()).isEqualTo(ErrorCode.IDEMPOTENT_PROCESSING.getCode());
            assertThat(e.getMessage()).contains("请勿重复提交");
            release.countDown();
            assertThat(first.get(3, java.util.concurrent.TimeUnit.SECONDS).getSource()).isEqualTo("AGENT_LLM");
        } finally {
            caller.shutdownNow();
        }
    }

    @Test
    @DisplayName("详情参数校验：id 为空 40001、不存在 40401")
    void detailValidation() {        BizException e1 = catchThrowableOfType(() -> runLogService.detail(ctx(), null), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException e2 = catchThrowableOfType(() -> runLogService.detail(ctx(), 999999L), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e2.getMessage()).contains("执行记录不存在");
    }

    @Test
    @DisplayName("券模板开始时间兜底：模型把 startTime 取整到未来时自动收敛为当前时间，确保可立即发券")
    void couponStartClamped() {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        String future = now.plusMinutes(10).format(DT);
        String end = now.plusDays(7).format(DT);
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("couponType", "FIXED");
        rule.put("thresholdAmount", 100);
        rule.put("discountAmount", 20);
        rule.put("validType", "DAYS_AFTER_GRANT");
        rule.put("validDays", 7);
        rule.put("perMemberLimit", 1);
        ObjectNode args = MAPPER.createObjectNode();
        args.put("name", "时间兜底券");
        args.put("activityType", "COUPON");
        args.set("ruleJson", rule);
        args.put("startTime", future);
        args.put("endTime", end);
        args.put("enable", true);
        com.restaurant.saas.marketing.service.ai.MarketingAgentTools.ToolOutcome out =
                agentTools.invoke(ctx(), com.restaurant.saas.marketing.service.ai.MarketingAgentTools.CREATE_ACTIVITY, args);
        assertThat(out.isOk()).isTrue();
        long id = out.getData().path("activityId").asLong();
        assertThat(out.getData().path("enabled").asBoolean()).isTrue();
        java.time.LocalDateTime start = jdbc.queryForObject(
                "SELECT start_time FROM mkt_activity WHERE id = ?", java.time.LocalDateTime.class, id);
        assertThat(start).isBeforeOrEqualTo(now.plusSeconds(1));
        assertThat(start).isAfter(now.minusMinutes(1));
    }

    // ===================== 执行历史数据范围 =====================

    private Long insertRun(Long tenantId, Long userId, String goal) {
        jdbc.update("INSERT INTO ai_agent_run (tenant_id, agent_type, user_id, goal, source, source_label, success, "
                        + "reply, step_count, total_elapsed_ms, activity_ids, steps_json, created_at) "
                        + "VALUES (?, 'MARKETING', ?, ?, 'AGENT_RULE', 'test', 1, 'ok', 1, 10, '', "
                        + "'[{\"index\":1,\"thought\":\"t\"}]', CURRENT_TIMESTAMP)",
                tenantId, userId, goal);
        return jdbc.queryForObject("SELECT MAX(id) FROM ai_agent_run", Long.class);
    }

    private UserContext storeCtx(long userId, Long... storeIds) {
        UserContext c = ctx();
        c.setUserId(userId);
        c.setDataScope("STORE");
        c.setStoreIds(Arrays.asList(storeIds));
        return c;
    }

    @Test
    @DisplayName("营销 Agent 执行历史按执行人收敛（门店仅见自己 run、读他人详情 40301；链主全部；跨租户 40401；列表无 steps）")
    void runHistoryScopedByOperator() throws Exception {
        jdbc.update("DELETE FROM ai_agent_run");
        Long runCa = insertRun(1L, 9001L, "RUN-CA");
        Long runStore = insertRun(1L, 9002L, "RUN-STORE");
        Long runOtherTenant = insertRun(2L, 9001L, "RUN-T2");
        try {
            // 门店账号 9002：仅见自己的 run，列表不含 steps
            com.restaurant.saas.common.result.PageResult<AiDtos.AgentRunHistoryVO> page9002 =
                    runLogService.page(storeCtx(9002L, 101L), 1, 10);
            assertThat(page9002.getTotal()).isEqualTo(1);
            assertThat(page9002.getList().get(0).getId()).isEqualTo(runStore);
            assertThat(page9002.getList().get(0).getGoal()).isEqualTo("RUN-STORE");
            assertThat(page9002.getList().get(0).getSteps()).isEmpty();
            // 本人详情可见完整轨迹
            assertThat(runLogService.detail(storeCtx(9002L, 101L), runStore).getSteps()).hasSize(1);
            // 读链主/他人 run 详情 → 40301
            BizException denied = catchThrowableOfType(
                    () -> runLogService.detail(storeCtx(9002L, 101L), runCa), BizException.class);
            assertThat(denied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
            assertThat(denied.getMessage()).contains("无权查看");
            // 门店 9001 只见自己的 run
            assertThat(runLogService.page(storeCtx(9001L, 101L), 1, 10).getList())
                    .extracting(AiDtos.AgentRunHistoryVO::getId).containsExactly(runCa);
            // 链主 ALL：可见本租户全部（2 条），不含其他租户
            assertThat(runLogService.page(ctx(), 1, 10).getTotal()).isEqualTo(2);
            assertThat(runLogService.detail(ctx(), runCa).getId()).isEqualTo(runCa);
            assertThat(runLogService.detail(ctx(), runStore).getId()).isEqualTo(runStore);
            // 跨租户仍 40401
            UserContext tenant2 = ctx();
            tenant2.setTenantId(2L);
            assertThat(runLogService.page(tenant2, 1, 10).getTotal()).isEqualTo(1);
            assertThat(runLogService.page(tenant2, 1, 10).getList().get(0).getId()).isEqualTo(runOtherTenant);
            BizException nf = catchThrowableOfType(() -> runLogService.detail(tenant2, runCa), BizException.class);
            assertThat(nf.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

            // MockMvc：门店 9002 只拿到 1 条；读链主详情 40301
            mockMvc.perform(get("/api/marketing/ai/agent/runs")
                            .param("pageNum", "1").param("pageSize", "10")
                            .header("X-User-Id", "9002").header("X-Tenant-Id", "1")
                            .header("X-Data-Scope", "STORE").header("X-Store-Ids", "101")
                            .header("X-Permissions", "*"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.list[0].id").value(runStore));
            mockMvc.perform(get("/api/marketing/ai/agent/runs/" + runCa)
                            .header("X-User-Id", "9002").header("X-Tenant-Id", "1")
                            .header("X-Data-Scope", "STORE").header("X-Store-Ids", "101")
                            .header("X-Permissions", "*"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40301));
        } finally {
            jdbc.update("DELETE FROM ai_agent_run WHERE goal LIKE 'RUN-%'");
        }
    }
}
