package com.restaurant.saas.insight.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.framework.ai.LlmClient;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 经营参谋闭环集成测试（CI 临时 MySQL 实例 + Flyway，Mock 五个 Feign 下游与大模型）：
 * ① 人工确认 → 转交营销 Agent 执行 → 重复点击幂等回放 → 同 run+建议在途重复 40909 → 复盘（未到期 PENDING / 到期 DONE + 自动复盘）；
 * ② 执行护栏（未确认、非可执行建议、缺少 marketing:ai:use、越权查看他人执行）；
 * ③ 定时巡检（配置开启、立即巡检、patrolAll 原子抢占同一天只跑一次、按订阅数据范围 STORE 取数）。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_insight?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.insight.patrol.enabled=false",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
@MockitoSettings(strictness = Strictness.LENIENT)
class InsightClosedLoopTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private InsightPatrolService patrolService;
    @Autowired
    private InsightActionExecutionService executionService;

    @MockBean
    private TradeFeignClient tradeFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;
    @MockBean
    private ProductFeignClient productFeignClient;
    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private LlmClient llmClient;

    // ===================== 夹具 =====================

    private static InsightApiDtos.PeriodOverview overview(String paid, long orders, String avg, int paying, int repeat,
                                                          double repeatRate, String refund) {
        InsightApiDtos.PeriodOverview o = new InsightApiDtos.PeriodOverview();
        o.setPaidAmount(new BigDecimal(paid));
        o.setOrderCount(orders);
        o.setAvgTicket(new BigDecimal(avg));
        o.setPromoAmount(new BigDecimal("1200.00"));
        o.setRefundAmount(new BigDecimal(refund));
        o.setPayingMembers(paying);
        o.setRepeatBuyers(repeat);
        o.setRepeatRate(repeatRate);
        return o;
    }

    private static InsightApiDtos.StoreSales store(long id, String paid, long orders, int members) {
        InsightApiDtos.StoreSales s = new InsightApiDtos.StoreSales();
        s.setStoreId(id);
        s.setPaidAmount(new BigDecimal(paid));
        s.setOrderCount(orders);
        s.setPayingMembers(members);
        return s;
    }

    private static InsightApiDtos.TradeReport tradeFixture() {
        InsightApiDtos.TradeReport t = new InsightApiDtos.TradeReport();
        t.setCurrent(overview("20000.00", 100, "200.00", 80, 12, 0.15, "300.00"));
        t.setPrevious(overview("26000.00", 104, "250.00", 90, 20, 0.222, "200.00"));
        InsightApiDtos.DailyPoint d1 = new InsightApiDtos.DailyPoint();
        d1.setDate("2026-11-01");
        d1.setPaidAmount(new BigDecimal("12000.00"));
        d1.setOrderCount(60);
        InsightApiDtos.DailyPoint d2 = new InsightApiDtos.DailyPoint();
        d2.setDate("2026-11-02");
        d2.setPaidAmount(new BigDecimal("8000.00"));
        d2.setOrderCount(40);
        t.setDaily(Arrays.asList(d1, d2));
        t.setStoreRanking(Arrays.asList(store(101L, "16000.00", 80, 60), store(102L, "4000.00", 20, 20)));
        InsightApiDtos.ProductSales p1 = new InsightApiDtos.ProductSales();
        p1.setProductId(1L);
        p1.setProductName("招牌牛肉面");
        p1.setQty(50);
        p1.setAmount(new BigDecimal("1500.00"));
        t.setTopProducts(Arrays.asList(p1));
        t.setSoldProductCount(2);
        return t;
    }

    private static InsightApiDtos.MemberHealth healthFixture() {
        InsightApiDtos.MemberHealth h = new InsightApiDtos.MemberHealth();
        h.setFrom("2026-11-01");
        h.setTo("2026-11-30");
        h.setTotalMembers(200);
        h.setNewMembers(15);
        h.setDormantMembers(80);
        h.setNeverPurchasedMembers(40);
        h.setDormantRate(0.40);
        h.setDormantDays(30);
        return h;
    }

    private static InsightApiDtos.CouponEffect couponFixture() {
        InsightApiDtos.CouponEffect c = new InsightApiDtos.CouponEffect();
        c.setGranted(50);
        c.setUsed(4);
        c.setUnused(40);
        c.setExpired(6);
        c.setUsedRate(0.08);
        InsightApiDtos.CouponEffect prev = new InsightApiDtos.CouponEffect();
        prev.setGranted(40);
        prev.setUsed(6);
        prev.setUsedRate(0.15);
        c.setPrevious(prev);
        return c;
    }

    private static InsightApiDtos.CouponEffect reviewCouponFixture() {
        InsightApiDtos.CouponEffect c = new InsightApiDtos.CouponEffect();
        c.setGranted(20);
        c.setUsed(5);
        c.setUnused(15);
        c.setExpired(0);
        c.setUsedRate(0.25);
        InsightApiDtos.CouponEffect prev = new InsightApiDtos.CouponEffect();
        prev.setGranted(20);
        prev.setUsed(2);
        prev.setUsedRate(0.10);
        c.setPrevious(prev);
        return c;
    }

    private static InsightApiDtos.ProductCatalog catalogFixture() {
        InsightApiDtos.ProductCatalog cat = new InsightApiDtos.ProductCatalog();
        cat.setOnSaleProductCount(20);
        cat.setOnSaleStoreProductCount(10);
        return cat;
    }

    private static OrgStoreDTO orgStore(long id, String name) {
        OrgStoreDTO s = new OrgStoreDTO();
        s.setId(id);
        s.setTenantId(1L);
        s.setBrandId(1L);
        s.setName(name);
        return s;
    }

    private static MarketingApiDtos.AgentRunInternalResp agentResp(MarketingApiDtos.AgentRunInternalReq req) {
        MarketingApiDtos.AgentRunInternalResp r = new MarketingApiDtos.AgentRunInternalResp();
        r.setRunId(7001L);
        r.setRuntimeRunId("rt-7001");
        r.setTokensUsed(123);
        r.setFallbackReason("");
        r.setGoal(req == null ? null : req.getGoal());
        r.setReply("已创建定向发券活动并执行：目标 20 人，已发 18 人，跳过 2 人");
        r.setSource("AGENT_LLM");
        r.setSourceLabel("Agent · 大模型工具调用（deepseek-chat）");
        r.setSuccess(true);
        r.setStepCount(2);
        r.setTotalElapsedMs(1200L);
        r.setActivityIds(new ArrayList<>(Arrays.asList(100L)));
        r.setSegmentId(901L);
        r.setSegmentCount(20);
        r.setCampaignTotal(20);
        r.setCampaignSent(18);
        r.setCampaignSkipped(2);
        r.setCampaignFailed(0);
        return r;
    }

    @BeforeEach
    void setUpMocks() {
        jdbc.update("DELETE FROM insight_action_execution");
        jdbc.update("DELETE FROM insight_patrol_subscription");
        jdbc.update("DELETE FROM insight_agent_run");

        doReturn(false).when(llmClient).isLlmAvailable();
        doReturn("deepseek-chat").when(llmClient).modelName();

        doAnswer(inv -> tradeFixture()).when(tradeFeignClient)
                .insightReport(anyLong(), anyString(), anyString(), anyString(), any(), any());
        doAnswer(inv -> healthFixture()).when(memberFeignClient)
                .insightHealth(anyLong(), anyString(), anyString(), anyString(), any(), any(), anyInt());
        doAnswer(inv -> couponFixture()).when(marketingFeignClient)
                .insightCouponEffect(anyLong(), anyString(), anyString(), anyString(), any(), any());
        doAnswer(inv -> catalogFixture()).when(productFeignClient).insightCatalog(anyLong(), any());
        doAnswer(inv -> Arrays.asList(orgStore(101L, "湖滨店"), orgStore(102L, "城西店")))
                .when(orgFeignClient).listStores(any(), any());
        doAnswer(inv -> agentResp(inv.getArgument(0))).when(marketingFeignClient)
                .insightAgentRun(any(MarketingApiDtos.AgentRunInternalReq.class));
    }

    // ===================== 辅助 =====================

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, long userId, String scope,
                                             String storeIds, String permissions) {
        req.header("X-User-Id", String.valueOf(userId)).header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Data-Scope", scope).header("X-Permissions", permissions);
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    private JsonNode performJson(MockHttpServletRequestBuilder req, int expectStatus) throws Exception {
        String resp = mockMvc.perform(req).andExpect(status().is(expectStatus))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return MAPPER.readTree(resp);
    }

    private long createRun(long userId, String scope, String storeIds) throws Exception {
        JsonNode body = performJson(as(post("/api/insight/ai/agent/run"), userId, scope, storeIds, "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"goal\":\"帮我看看上个月整体经营情况，重点看会员复购和券核销，有问题给我建议\"}"), 200);
        long runId = body.path("data").path("runId").asLong();
        assertThat(runId).isPositive();
        return runId;
    }

    // ===================== 用例 =====================

    @Test
    @DisplayName("闭环：人工确认 → 转交营销 Agent 执行并落库 → 重复点击幂等回放 → 复盘 PENDING → 到期 DONE 自动复盘")
    void executeReplayAndReviewFlow() throws Exception {
        long runId = createRun(9001L, "ALL", null);

        // 1) 未确认（confirmed 缺失）不允许执行
        performJson(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"runId\":" + runId + ",\"actionCode\":\"CHURN_HIGH\"}"), 400);

        // 2) 人工确认后执行：转交营销 Agent，结果落库
        String execBody = mockMvc.perform(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":" + runId + ",\"actionCode\":\"CHURN_HIGH\",\"confirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.alreadyExecuted").value(false))
                .andExpect(jsonPath("$.data.marketingRunId").value(7001))
                .andExpect(jsonPath("$.data.marketingTokensUsed").value(123))
                .andExpect(jsonPath("$.data.activityIds[0]").value(100))
                .andExpect(jsonPath("$.data.campaignSent").value(18))
                .andExpect(jsonPath("$.data.reviewStatus").value("PENDING"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode exec = MAPPER.readTree(execBody).path("data");
        long execId = exec.path("id").asLong();
        assertThat(execId).isPositive();

        // 营销 Agent 收到的目标来自规则诊断（不是模型编造），并带上确认人的数据范围与绑定执行 ID 的幂等键
        ArgumentCaptor<MarketingApiDtos.AgentRunInternalReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.AgentRunInternalReq.class);
        verify(marketingFeignClient, times(1)).insightAgentRun(cap.capture());
        MarketingApiDtos.AgentRunInternalReq sent = cap.getValue();
        assertThat(sent.getGoal()).isEqualTo("给沉睡会员发一张满50减10的券，明天开始持续7天，执行并告诉我结果");
        assertThat(sent.getTenantId()).isEqualTo(1L);
        assertThat(sent.getUserId()).isEqualTo(9001L);
        assertThat(sent.getDataScope()).isEqualTo("ALL");
        assertThat(sent.getIdempotencyKey()).isEqualTo("insight-exec-" + execId);
        assertThat(jdbc.queryForObject("SELECT status FROM insight_action_execution WHERE id=?", String.class, execId)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT marketing_run_id FROM insight_action_execution WHERE id=?", Long.class, execId)).isEqualTo(7001L);

        // 3) 重复点击：直接回放已有结果，不再调用营销 Agent（不重复发券）
        mockMvc.perform(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":" + runId + ",\"actionCode\":\"CHURN_HIGH\",\"confirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(execId))
                .andExpect(jsonPath("$.data.alreadyExecuted").value(true))
                .andExpect(jsonPath("$.data.reply").value("已创建定向发券活动并执行：目标 20 人，已发 18 人，跳过 2 人"));
        verify(marketingFeignClient, times(1)).insightAgentRun(any(MarketingApiDtos.AgentRunInternalReq.class));

        // 4) 执行记录查询：按分析、分页、详情
        mockMvc.perform(as(get("/api/insight/ai/runs/" + runId + "/executions"), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].actionCode").value("CHURN_HIGH"));
        mockMvc.perform(as(get("/api/insight/ai/executions"), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(execId));
        mockMvc.perform(as(get("/api/insight/ai/executions/" + execId), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.marketingSource").value("AGENT_LLM"));

        // 5) 复盘：执行后未到第 3 天 → PENDING（带最早复盘日），不落缓存
        mockMvc.perform(as(get("/api/insight/ai/executions/" + execId + "/review"), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.readyAt").isNotEmpty());
        assertThat(jdbc.queryForObject("SELECT review_json FROM insight_action_execution WHERE id=?", String.class, execId)).isNull();

        // 6) 模拟执行发生在 10 天前 → 复盘到期：券核销率 25% ≥ 基准 15%，对比基线 10% 提升 15pct → GOOD
        doAnswer(inv -> reviewCouponFixture()).when(marketingFeignClient)
                .insightCouponEffect(anyLong(), anyString(), anyString(), anyString(), any(), any());
        jdbc.update("UPDATE insight_action_execution SET created_at = DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 10 DAY) WHERE id = ?", execId);
        mockMvc.perform(as(get("/api/insight/ai/executions/" + execId + "/review"), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.verdict").value("GOOD"))
                .andExpect(jsonPath("$.data.verdictLabel").value("复盘达标"))
                .andExpect(jsonPath("$.data.granted").value(20))
                .andExpect(jsonPath("$.data.used").value(5))
                .andExpect(jsonPath("$.data.usedRatePct").value(25.0))
                .andExpect(jsonPath("$.data.prevUsedRatePct").value(10.0))
                .andExpect(jsonPath("$.data.usedRateChangePct").value(15.0));
        assertThat(jdbc.queryForObject("SELECT review_status FROM insight_action_execution WHERE id=?", String.class, execId)).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT review_json FROM insight_action_execution WHERE id=?", String.class, execId)).contains("GOOD");

        // 7) 自动复盘批量任务：重置为待复盘且到期 → refreshDueReviews 处理后重新落库
        jdbc.update("UPDATE insight_action_execution SET review_status = 'PENDING', review_json = NULL, reviewed_at = NULL WHERE id = ?", execId);
        assertThat(executionService.refreshDueReviews()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT review_status FROM insight_action_execution WHERE id=?", String.class, execId)).isEqualTo("DONE");
    }

    @Test
    @DisplayName("执行护栏：非可执行建议、未知建议、缺少 marketing:ai:use、越权执行他人记录、同建议在途重复 40909")
    void executeGuards() throws Exception {
        long runId = createRun(9001L, "ALL", null);
        String base = "{\"runId\":" + runId + ",\"actionCode\":\"%s\",\"confirmed\":true}";

        // 非可执行建议（营收下滑只有复盘建议）
        performJson(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content(String.format(base, "REVENUE_DROP")), 400);
        // 未知建议
        performJson(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content(String.format(base, "NOT_EXIST")), 400);
        // 缺少营销执行权限（有 insight:ai:use 但无 marketing:ai:use）
        performJson(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "insight:ai:use")
                .contentType(MediaType.APPLICATION_JSON)
                .content(String.format(base, "CHURN_HIGH")), 403);
        // 门店账号越权执行他人的分析
        performJson(as(post("/api/insight/ai/actions/execute"), 9002L, "STORE", "101", "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content(String.format(base, "CHURN_HIGH")), 403);
        verify(marketingFeignClient, times(0)).insightAgentRun(any());

        // 同一条建议已有在途执行记录 → 40909
        jdbc.update("INSERT INTO insight_action_execution (tenant_id, user_id, run_id, action_code, status, success, review_status, activity_ids_json) "
                + "VALUES (1, 9001, ?, 'CHURN_HIGH', 'RUNNING', 0, 'PENDING', '[]')", runId);
        mockMvc.perform(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format(base, "CHURN_HIGH")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40909));
        verify(marketingFeignClient, times(0)).insightAgentRun(any());
    }

    @Test
    @DisplayName("执行失败也落库留痕：营销 Agent 抛错 → FAILED + errorMsg，不重复调用")
    void executeFailurePersisted() throws Exception {
        long runId = createRun(9001L, "ALL", null);
        doAnswer(inv -> {
            throw new IllegalStateException("营销服务不可用");
        }).when(marketingFeignClient).insightAgentRun(any(MarketingApiDtos.AgentRunInternalReq.class));

        mockMvc.perform(as(post("/api/insight/ai/actions/execute"), 9001L, "ALL", null, "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":" + runId + ",\"actionCode\":\"CHURN_HIGH\",\"confirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.success").value(false))
                .andExpect(jsonPath("$.data.errorMsg").isNotEmpty());
        assertThat(jdbc.queryForObject("SELECT status FROM insight_action_execution WHERE run_id=?", String.class, runId)).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("定时巡检：开关/周期配置 → 立即巡检刷新状态 → 跨天抢占同一订阅一天只巡检一次 → 按 STORE 范围取数")
    void patrolConfigAndScheduledClaim() throws Exception {
        // 默认未开启、默认近 7 天
        mockMvc.perform(as(get("/api/insight/ai/patrol"), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.periodKey").value("last_7_days"))
                .andExpect(jsonPath("$.data.periodLabel").value("近7天"));

        // 开启巡检
        mockMvc.perform(as(put("/api/insight/ai/patrol"), 9001L, "ALL", null, "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"periodKey\":\"last_7_days\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.periodKey").value("last_7_days"));
        assertThat(jdbc.queryForObject("SELECT enabled FROM insight_patrol_subscription WHERE tenant_id=1 AND user_id=9001", Integer.class)).isEqualTo(1);

        // 不支持的周期被拒
        performJson(as(put("/api/insight/ai/patrol"), 9001L, "ALL", null, "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"periodKey\":\"yesterday\"}"), 400);

        // 立即巡检：真实跑一次分析（规则路径），返回报告与 runId，并刷新巡检状态
        String patrolBody = mockMvc.perform(as(post("/api/insight/ai/patrol/run-now"), 9001L, "ALL", null, "*")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"periodKey\":\"last_7_days\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.source").value("INSIGHT_RULE"))
                .andExpect(jsonPath("$.data.report.anomalies").isArray())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long runNowId = MAPPER.readTree(patrolBody).path("data").path("runId").asLong();
        assertThat(runNowId).isPositive();
        assertThat(jdbc.queryForObject("SELECT trigger_type FROM insight_agent_run WHERE id=?", String.class, runNowId)).isEqualTo("PATROL_MANUAL");
        assertThat(jdbc.queryForObject("SELECT alerted FROM insight_agent_run WHERE id=?", Integer.class, runNowId)).isEqualTo(1);

        mockMvc.perform(as(get("/api/insight/ai/patrol"), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastRunId").value(runNowId))
                .andExpect(jsonPath("$.data.hasAlert").value(true))
                .andExpect(jsonPath("$.data.lastAnomalyCount").isNumber())
                .andExpect(jsonPath("$.data.lastPatrolAt").isNotEmpty());

        // 第二个订阅：门店店长（STORE/101），同样开启巡检
        mockMvc.perform(as(put("/api/insight/ai/patrol"), 9002L, "STORE", "101", "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"periodKey\":\"last_7_days\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));
        assertThat(jdbc.queryForObject("SELECT data_scope FROM insight_patrol_subscription WHERE tenant_id=1 AND user_id=9002", String.class)).isEqualTo("STORE");
        assertThat(jdbc.queryForObject("SELECT store_ids FROM insight_patrol_subscription WHERE tenant_id=1 AND user_id=9002", String.class)).isEqualTo("101");

        // 定时巡检：两个订阅各跑一次；再次调用当天全部跳过（原子抢占）
        assertThat(patrolService.patrolAll()).isEqualTo(2);
        assertThat(patrolService.patrolAll()).isEqualTo(0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM insight_agent_run WHERE trigger_type='SCHEDULED'", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM insight_agent_run WHERE trigger_type='SCHEDULED' AND user_id=9002", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT trigger_type FROM insight_agent_run WHERE trigger_type='SCHEDULED' AND user_id=9002", String.class)).isEqualTo("SCHEDULED");
        assertThat(jdbc.queryForObject("SELECT last_run_id FROM insight_patrol_subscription WHERE user_id=9001", Long.class)).isPositive();

        // 门店订阅的巡检按 STORE 范围取数（数据范围 = 执行范围）
        verify(tradeFeignClient, atLeastOnce()).insightReport(eq(1L), anyString(), anyString(), eq("STORE"), isNull(), any());
    }
}
