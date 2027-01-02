package com.restaurant.saas.insight.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.LlmException;
import com.restaurant.saas.insight.dto.InsightDtos;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 经营参谋 Agent 集成测试（CI 临时 MySQL 实例 + Flyway 落库，Mock 五个 Feign 下游与大模型）：
 * 规则诊断落库与报告结构、数据范围透传、交易数据源故障部分降级、LLM 工具循环（轨迹回放 + Token 记账）、
 * 零工具证据护栏、LLM 异常降级、历史分页/详情/越权、权限点与参数校验。
 * 夹具（每个周期返回同一组数据）：本期净营收 20000 / 100 单 / 复购率 15%，上期 26000 / 104 单 / 22.2%；
 * 门店 101 湖滨店 16000、102 城西店 4000；会员 200 人 / 沉睡 80 人（40%）；发券 50 核销 4（8%）；在售 20 动销 2。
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
class InsightAgentServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private InsightAgentService agentService;
    @org.springframework.beans.factory.annotation.Autowired
    private InsightDataGateway gateway;

    @Test
    void gatewayLimitsStoreNamesAndRejectsMissingScope() {
        InsightPeriod period = InsightPeriod.resolve("last_7_days");
        assertThat(gateway.load(ctx(1L,"STORE","101"),period).getStoreNames()).containsOnlyKeys(101L);
        assertThat(gateway.load(ctx(1L,null),period).getStoreNames()).isEmpty();
        UserContext other=ctx(1L,"ALL");
        other.setTenantId(2L);
        assertThat(gateway.load(other,period).getStoreNames()).isEmpty();
    }
    @org.springframework.beans.factory.annotation.Autowired
    private com.restaurant.saas.insight.controller.OperatingCenterController center;

    @Test
    void operatingCenterRestrictsStoreAndTenant() {
        UserContext limited=ctx(9001L,"STORE","101");
        java.util.Map<String,Object> result=center.report(limited,"last_7_days",101L);
        assertThat(result.get("stores").toString()).contains("湖滨店").doesNotContain("城西店");
        assertThat(result).containsKeys("priorStores","priorProducts","diagnosis");
        org.junit.jupiter.api.Assertions.assertThrows(com.restaurant.saas.common.exception.BizException.class,
                ()->center.report(limited,"last_7_days",102L));
        limited.setTenantId(2L);
        org.junit.jupiter.api.Assertions.assertThrows(com.restaurant.saas.common.exception.BizException.class,
                ()->center.report(limited,"last_7_days",101L));
        org.junit.jupiter.api.Assertions.assertThrows(com.restaurant.saas.common.exception.BizException.class,
                ()->center.report(ctx(1L,"BRAND"),"last_7_days",null));
    }
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;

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
        InsightApiDtos.ProductSales p2 = new InsightApiDtos.ProductSales();
        p2.setProductId(2L);
        p2.setProductName("酸梅汤");
        p2.setQty(80);
        p2.setAmount(new BigDecimal("800.00"));
        t.setTopProducts(Arrays.asList(p1, p2));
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

    @BeforeEach
    void setUpMocks() {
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
    }

    private UserContext ctx(long userId, String scope, String... storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(1L);
        c.setUserId(userId);
        c.setUsername("mgr");
        c.setDataScope(scope);
        if (storeIds != null && storeIds.length > 0) {
            List<Long> ids = new ArrayList<>();
            for (String s : storeIds) ids.add(Long.valueOf(s));
            c.setStoreIds(ids);
        }
        return c;
    }

    private InsightDtos.AgentRunReq req(String goal) {
        InsightDtos.AgentRunReq r = new InsightDtos.AgentRunReq();
        r.setGoal(goal);
        return r;
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, long userId, String scope,
                                             String storeIds, String permissions) {
        req.header("X-User-Id", String.valueOf(userId)).header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Data-Scope", scope).header("X-Permissions", permissions);
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    private static List<String> codes(JsonNode anomalies) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : anomalies) out.add(n.path("code").asText());
        return out;
    }

    private JsonNode postRunJson(long userId, String scope, String storeIds, String permissions, String body) throws Exception {
        String resp = mockMvc.perform(as(post("/api/insight/ai/agent/run"), userId, scope, storeIds, permissions)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return MAPPER.readTree(resp).path("data");
    }

    // ===================== 用例 =====================

    @Test
    @DisplayName("规则模式：『上个月经营情况』→ 聚合四域数据 + 规则诊断 + 确定性报告，落库 insight_agent_run 并透传运行时信息")
    void ruleDiagnosisEndToEnd() throws Exception {
        String goal = "帮我看看上个月整体经营情况，重点看会员复购和券核销，有问题给我建议";
        JsonNode data = postRunJson(9001L, "ALL", null, "*", "{\"goal\":\"" + goal + "\"}");

        assertThat(data.path("source").asText()).isEqualTo("INSIGHT_RULE");
        assertThat(data.path("sourceLabel").asText()).contains("内置规则诊断").contains("未配置 AI_API_KEY");
        assertThat(data.path("success").asBoolean()).isTrue();
        assertThat(data.path("periodKey").asText()).isEqualTo("last_month");
        assertThat(data.path("periodLabel").asText()).isEqualTo("上月");
        assertThat(data.path("runId").asLong()).isPositive();
        assertThat(data.path("runtimeRunId").asText()).isNotBlank();
        assertThat(data.path("tokensUsed").asInt()).isZero();

        // 结构化报告：数字与上游返回完全一致，不做任何模型加工
        JsonNode report = data.path("report");
        assertThat(report.path("periodKey").asText()).isEqualTo("last_month");
        assertThat(report.path("scopeLabel").asText()).isEqualTo("全部门店");
        JsonNode ov = report.path("overview");
        assertThat(new BigDecimal(ov.path("paidAmount").asText())).isEqualByComparingTo("20000.00");
        assertThat(ov.path("orderCount").asLong()).isEqualTo(100);
        assertThat(new BigDecimal(ov.path("avgTicket").asText())).isEqualByComparingTo("200.00");
        assertThat(ov.path("payingMembers").asInt()).isEqualTo(80);
        assertThat(ov.path("repeatBuyers").asInt()).isEqualTo(12);
        assertThat(ov.path("repeatRatePct").asDouble()).isEqualTo(15.0);
        assertThat(ov.path("revenueChangePct").asDouble()).isEqualTo(-23.1);
        assertThat(ov.path("orderChangePct").asDouble()).isEqualTo(-3.8);
        assertThat(ov.path("avgTicketChangePct").asDouble()).isEqualTo(-20.0);
        assertThat(ov.path("repeatRateChangePct").asDouble()).isEqualTo(-7.2);
        assertThat(ov.path("dailyTrend")).hasSize(2);
        assertThat(report.path("storeRanking").get(0).path("storeName").asText()).isEqualTo("湖滨店");
        assertThat(report.path("storeRanking").get(0).path("sharePct").asDouble()).isEqualTo(80.0);
        assertThat(report.path("memberHealth").path("dormantRatePct").asDouble()).isEqualTo(40.0);
        assertThat(report.path("couponEffect").path("usedRatePct").asDouble()).isEqualTo(8.0);
        assertThat(report.path("productInsight").path("sellThroughRatePct").asDouble()).isEqualTo(10.0);
        assertThat(report.path("productInsight").path("topProducts")).hasSize(2);

        // 规则诊断：七项异常按严重度与规则顺序输出；唯一可执行动作是沉睡会员召回券
        assertThat(codes(report.path("anomalies")))
                .containsExactly("REVENUE_DROP", "REPEAT_LOW", "TICKET_DROP", "STORE_GAP", "SLOW_MOVING", "CHURN_HIGH", "COUPON_LOW");
        JsonNode actions = report.path("actions");
        assertThat(actions).hasSize(6);
        int executable = 0;
        String marketingGoal = null;
        for (JsonNode a : actions) {
            if (a.path("executable").asBoolean()) {
                executable++;
                marketingGoal = a.path("marketingGoal").asText();
                assertThat(a.path("code").asText()).isEqualTo("CHURN_HIGH");
                assertThat(a.path("title").asText()).isEqualTo("给沉睡会员发满50减10召回券");
            }
        }
        assertThat(executable).isEqualTo(1);
        assertThat(marketingGoal).isEqualTo("给沉睡会员发一张满50减10的券，明天开始持续7天，执行并告诉我结果");

        // 确定性结论文案：服务端生成，包含关键数字、问题与可一键执行提示
        String reply = data.path("reply").asText();
        assertThat(reply).contains("上月经营诊断 · 全部门店").contains("¥20,000.00").contains("-23.1%")
                .contains("[高] 营收环比下滑").contains("沉睡会员").contains("可一键转交营销 Agent 执行");

        // 执行轨迹：1 步规划说明 + 6 个只读工具
        JsonNode steps = data.path("steps");
        assertThat(steps).hasSize(7);
        assertThat(steps.get(0).path("thought").asText()).contains("内置规则诊断").contains("上月");
        assertThat(steps.get(1).path("tool").asText()).isEqualTo("get_business_overview");
        assertThat(steps.get(1).path("ok").asBoolean()).isTrue();
        assertThat(steps.get(2).path("tool").asText()).isEqualTo("get_member_health");
        assertThat(steps.get(3).path("tool").asText()).isEqualTo("get_coupon_effect");
        assertThat(steps.get(4).path("tool").asText()).isEqualTo("get_product_insight");
        assertThat(steps.get(5).path("tool").asText()).isEqualTo("get_store_ranking");
        assertThat(steps.get(6).path("tool").asText()).isEqualTo("diagnose");
        assertThat(steps.get(6).path("result").asText()).contains("命中 7 项异常").contains("1 条可一键转交营销 Agent 执行");

        // 落库：执行记录 + 报告 JSON + 运行时信息
        long runId = data.path("runId").asLong();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM insight_agent_run WHERE id = ?", runId);
        assertThat(((Number) row.get("TENANT_ID")).longValue()).isEqualTo(1L);
        assertThat(((Number) row.get("USER_ID")).longValue()).isEqualTo(9001L);
        assertThat(row.get("GOAL")).isEqualTo(goal);
        assertThat(row.get("PERIOD_KEY")).isEqualTo("last_month");
        assertThat(row.get("SOURCE")).isEqualTo("INSIGHT_RULE");
        assertThat(((Number) row.get("SUCCESS")).intValue()).isEqualTo(1);
        assertThat(((Number) row.get("STEP_COUNT")).intValue()).isEqualTo(7);
        assertThat(String.valueOf(row.get("STEPS_JSON"))).contains("get_business_overview").contains("diagnose");
        assertThat(String.valueOf(row.get("REPORT_JSON"))).contains("CHURN_HIGH").contains("湖滨店");
        assertThat(String.valueOf(row.get("RUNTIME_RUN_ID"))).isEqualTo(data.path("runtimeRunId").asText());
        assertThat(((Number) row.get("TOKENS_USED")).intValue()).isZero();

        // 跨服务调用参数：统计周期为「上月」，范围 ALL，不传 brandId / storeIds
        InsightPeriod p = InsightPeriod.resolve("last_month");
        verify(tradeFeignClient).insightReport(1L, p.getFrom().toString(), p.getTo().toString(), "ALL", null, null);
        verify(memberFeignClient).insightHealth(1L, p.getFrom().toString(), p.getTo().toString(), "ALL", null, null, 30);
        verify(marketingFeignClient).insightCouponEffect(1L, p.getFrom().toString(), p.getTo().toString(), "ALL", null, null);
        verify(productFeignClient).insightCatalog(1L, null);
    }

    @Test
    @DisplayName("数据范围透传：门店店长（STORE/101）只带门店 101 取数，报告展示门店名称；不会调用全量参数")
    void dataScopePassedToAllServices() throws Exception {
        String goal = "帮我看看上个月的经营情况";
        JsonNode data = postRunJson(9002L, "STORE", "101", "*", "{\"goal\":\"" + goal + "\"}");

        InsightPeriod p = InsightPeriod.resolve("last_month");
        verify(tradeFeignClient).insightReport(1L, p.getFrom().toString(), p.getTo().toString(), "STORE", null,
                Collections.singletonList(101L));
        verify(memberFeignClient).insightHealth(1L, p.getFrom().toString(), p.getTo().toString(), "STORE", null,
                Collections.singletonList(101L), 30);
        verify(marketingFeignClient).insightCouponEffect(1L, p.getFrom().toString(), p.getTo().toString(), "STORE",
                null, Collections.singletonList(101L));
        verify(productFeignClient).insightCatalog(1L, Collections.singletonList(101L));

        assertThat(data.path("report").path("scopeLabel").asText()).isEqualTo("门店 湖滨店");
        JsonNode ranking = data.path("report").path("storeRanking");
        assertThat(ranking.get(0).path("storeName").asText()).isEqualTo("湖滨店");
        assertThat(ranking).hasSize(1);
        assertThat(data.path("report").toString()).doesNotContain("城西店");
    }

    @Test
    @DisplayName("部分降级：交易服务不可用时其余数据源照常分析（命中沉睡/券异常），报告标注数据告警且 success=false")
    void partialDegradationWhenTradeUnavailable() throws Exception {
        doThrow(new RuntimeException("connect timed out")).when(tradeFeignClient)
                .insightReport(anyLong(), anyString(), anyString(), anyString(), any(), any());

        JsonNode data = postRunJson(9001L, "ALL", null, "*", "{\"goal\":\"帮我看看上个月的经营情况\"}");

        assertThat(data.path("source").asText()).isEqualTo("INSIGHT_RULE");
        assertThat(data.path("success").asBoolean()).isFalse();
        JsonNode report = data.path("report");
        assertThat(report.path("overview").isMissingNode() || report.path("overview").isNull()).isTrue();
        assertThat(report.path("dataWarnings")).isNotEmpty();
        assertThat(report.path("dataWarnings").get(0).asText()).contains("交易数据暂不可用");
        List<String> codes = codes(report.path("anomalies"));
        assertThat(codes).contains("CHURN_HIGH", "COUPON_LOW");
        assertThat(codes).doesNotContain("REVENUE_DROP", "SLOW_MOVING", "STORE_GAP");
        assertThat(data.path("reply").asText()).contains("交易数据暂不可用");
        // 轨迹如实标记交易工具失败，其余工具成功
        JsonNode steps = data.path("steps");
        assertThat(steps.get(1).path("tool").asText()).isEqualTo("get_business_overview");
        assertThat(steps.get(1).path("ok").asBoolean()).isFalse();
        assertThat(steps.get(2).path("tool").asText()).isEqualTo("get_member_health");
        assertThat(steps.get(2).path("ok").asBoolean()).isTrue();
        assertThat(steps.get(6).path("tool").asText()).isEqualTo("diagnose");
        assertThat(steps.get(6).path("ok").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("大模型工具循环：两轮（工具调用 → 最终解读），轨迹回放 tool 消息，Token 记账并在运行时 worker 线程执行")
    void llmToolLoop() {
        doReturn(true).when(llmClient).isLlmAvailable();
        final List<String> threads = new CopyOnWriteArrayList<>();
        doAnswer(inv -> {
            threads.add(Thread.currentThread().getName());
            if (threads.size() == 1) {
                return new LlmClient.ChatResult("先看经营总览，再做规则诊断", Arrays.asList(
                        new LlmClient.ToolCall("call_1", "get_business_overview", "{\"period\":\"last_month\"}"),
                        new LlmClient.ToolCall("call_2", "diagnose", "{\"period\":\"last_month\"}")), 150);
            }
            return new LlmClient.ChatResult(
                    "上月净营收 ¥20,000.00，环比下滑 23.1%，最需关注沉睡会员占比偏高（40.0%）；建议优先给沉睡会员发满50减10召回券（可一键转交营销 Agent 执行）。",
                    Collections.emptyList(), 120);
        }).when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        InsightDtos.AgentRunVO vo = agentService.run(ctx(9001L, "ALL"), req("帮我看看上个月整体经营情况"));

        assertThat(vo.getSource()).isEqualTo("INSIGHT_LLM");
        assertThat(vo.getSourceLabel()).contains("大模型工具调用").contains("deepseek-chat");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getReply()).startsWith("上月净营收 ¥20,000.00").contains("可一键转交营销 Agent 执行");
        assertThat(vo.getTokensUsed()).isEqualTo(270);
        assertThat(vo.getFallbackReason()).isNullOrEmpty();
        assertThat(vo.getRuntimeRunId()).isNotBlank();
        assertThat(vo.getRunId()).isNotNull();
        assertThat(threads).hasSize(2).allMatch(t -> t.startsWith("saas-agent-"));

        // 轨迹：模型思考 + 两次工具调用；结构化报告仍由服务端根据同一份快照组装
        assertThat(vo.getSteps()).hasSize(3);
        assertThat(vo.getSteps().get(0).getThought()).contains("先看经营总览");
        assertThat(vo.getSteps().get(1).getTool()).isEqualTo("get_business_overview");
        assertThat(vo.getSteps().get(1).getOk()).isTrue();
        assertThat(vo.getSteps().get(2).getTool()).isEqualTo("diagnose");
        assertThat(vo.getSteps().get(2).getOk()).isTrue();
        assertThat(vo.getReport()).isNotNull();
        assertThat(vo.getReport().getPeriodKey()).isEqualTo("last_month");
        assertThat(vo.getReport().getOverview().getPaidAmount()).isEqualByComparingTo("20000.00");
        assertThat(vo.getReport().getAnomalies()).extracting(InsightDtos.AnomalyVO::getCode).contains("CHURN_HIGH");

        // 第二轮请求必须回放 assistant(tool_calls) 与两条 tool 观察结果
        ArgumentCaptor<ArrayNode> cap = ArgumentCaptor.forClass(ArrayNode.class);
        verify(llmClient, times(2)).chatWithTools(anyString(), cap.capture(), any(ArrayNode.class));
        ArrayNode second = cap.getAllValues().get(1);
        assertThat(second).hasSize(4);
        assertThat(second.get(1).path("role").asText()).isEqualTo("assistant");
        assertThat(second.get(1).path("tool_calls").get(0).path("id").asText()).isEqualTo("call_1");
        assertThat(second.get(2).path("role").asText()).isEqualTo("tool");
        assertThat(second.get(2).path("tool_call_id").asText()).isEqualTo("call_1");
        assertThat(second.get(2).path("content").asText()).contains("\"ok\":true").contains("paidAmount");
        assertThat(second.get(3).path("tool_call_id").asText()).isEqualTo("call_2");

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM insight_agent_run WHERE id = ?", vo.getRunId());
        assertThat(row.get("SOURCE")).isEqualTo("INSIGHT_LLM");
        assertThat(((Number) row.get("TOKENS_USED")).intValue()).isEqualTo(270);
        assertThat(String.valueOf(row.get("REPORT_JSON"))).contains("CHURN_HIGH");
    }

    @Test
    @DisplayName("证据护栏：大模型未调用任何工具直接输出结论 → 不采信，降级为内置规则诊断报告")
    void llmWithoutToolEvidenceFallsBack() {
        doReturn(true).when(llmClient).isLlmAvailable();
        doReturn(new LlmClient.ChatResult("我觉得营收下降是因为最近天气不好，建议多做活动。", Collections.emptyList(), 33))
                .when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        InsightDtos.AgentRunVO vo = agentService.run(ctx(9001L, "ALL"), req("帮我看看近30天的经营情况"));

        assertThat(vo.getSource()).isEqualTo("INSIGHT_RULE_FALLBACK");
        assertThat(vo.getSourceLabel()).contains("已降级");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getReport()).isNotNull();
        assertThat(vo.getReport().getPeriodKey()).isEqualTo("last_30_days");
        assertThat(vo.getReport().getOverview().getPaidAmount()).isEqualByComparingTo("20000.00");
        // 最终结论来自规则报告而非模型编造内容
        assertThat(vo.getReply()).contains("近30天经营诊断").doesNotContain("天气");
        assertThat(vo.getSteps()).allMatch(s -> s.getThought() != null || s.getTool() != null);
        assertThat(vo.getSteps().get(vo.getSteps().size() - 1).getTool()).isEqualTo("diagnose");
        verify(llmClient, times(1)).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM insight_agent_run WHERE id = ?", vo.getRunId());
        assertThat(row.get("SOURCE")).isEqualTo("INSIGHT_RULE_FALLBACK");
        assertThat(((Number) row.get("SUCCESS")).intValue()).isEqualTo(1);
    }

    @Test
    @DisplayName("大模型异常降级：调用失败（运行时重试后）→ fallbackReason=LLM_FAILED，仍返回完整规则诊断报告")
    void llmFailureFallsBackToRuleReport() {
        doReturn(true).when(llmClient).isLlmAvailable();
        doThrow(new LlmException("AI 服务调用失败: timeout"))
                .when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        InsightDtos.AgentRunVO vo = agentService.run(ctx(9001L, "ALL"), req("帮我看看上个月的经营情况"));

        assertThat(vo.getSource()).isEqualTo("INSIGHT_RULE_FALLBACK");
        assertThat(vo.getFallbackReason()).isEqualTo("LLM_FAILED");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getReport()).isNotNull();
        assertThat(vo.getReport().getPeriodKey()).isEqualTo("last_month");
        assertThat(vo.getReport().getOverview().getPaidAmount()).isEqualByComparingTo("20000.00");
        assertThat(vo.getRuntimeRunId()).isNotBlank();
        // 运行时默认重试 2 次
        verify(llmClient, times(2)).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM insight_agent_run WHERE id = ?", vo.getRunId());
        assertThat(row.get("SOURCE")).isEqualTo("INSIGHT_RULE_FALLBACK");
        assertThat(row.get("FALLBACK_REASON")).isEqualTo("LLM_FAILED");
        assertThat(String.valueOf(row.get("REPORT_JSON"))).contains("CHURN_HIGH");
    }

    @Test
    @DisplayName("历史接口：列表仅摘要、详情含报告与轨迹；非 ALL 账号看不到他人记录；未授权/缺权限点/空目标均被拦截")
    void historyScopeAndGuards() throws Exception {
        InsightDtos.AgentRunVO vo = agentService.run(ctx(9001L, "ALL"), req("帮我看看上个月的经营情况"));
        assertThat(vo.getRunId()).isNotNull();

        // 列表：本人（ALL）可见，且不含 steps / report 明细
        mockMvc.perform(as(get("/api/insight/ai/agent/runs"), 9001L, "ALL", null, "*")
                        .param("pageNum", "1").param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.list[0].id").value(vo.getRunId()))
                .andExpect(jsonPath("$.data.list[0].periodKey").value("last_month"))
                .andExpect(jsonPath("$.data.list[0].source").value("INSIGHT_RULE"))
                .andExpect(jsonPath("$.data.list[0].steps").isEmpty())
                .andExpect(jsonPath("$.data.list[0].report").doesNotExist());

        // 详情：包含完整报告与轨迹
        mockMvc.perform(as(get("/api/insight/ai/agent/runs/" + vo.getRunId()), 9001L, "ALL", null, "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(vo.getRunId()))
                .andExpect(jsonPath("$.data.report.overview.paidAmount").value(20000.00))
                .andExpect(jsonPath("$.data.report.anomalies[0].code").value("REVENUE_DROP"))
                .andExpect(jsonPath("$.data.steps[1].tool").value("get_business_overview"))
                .andExpect(jsonPath("$.data.reply").value(org.hamcrest.Matchers.containsString("上月经营诊断")));

        // 其他账号（非 ALL）：列表为空，详情越权 403
        mockMvc.perform(as(get("/api/insight/ai/agent/runs"), 9002L, "STORE", "101", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/insight/ai/agent/runs/" + vo.getRunId()), 9002L, "STORE", "101", "*"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        // 不存在 / 跨租户记录 → 404
        mockMvc.perform(as(get("/api/insight/ai/agent/runs/999999"), 9001L, "ALL", null, "*"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));

        // 权限点缺失 → 403，且提示所需权限点
        mockMvc.perform(as(post("/api/insight/ai/agent/run"), 9001L, "ALL", null, "marketing:ai:use")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"goal\":\"看看经营情况\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.msg", org.hamcrest.Matchers.containsString("insight:ai:use")));

        // 参数校验：空目标 / 超长目标 → 400
        mockMvc.perform(as(post("/api/insight/ai/agent/run"), 9001L, "ALL", null, "insight:ai:use")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"goal\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
        StringBuilder longGoal = new StringBuilder();
        for (int i = 0; i < 301; i++) longGoal.append('看');
        mockMvc.perform(as(post("/api/insight/ai/agent/run"), 9001L, "ALL", null, "insight:ai:use")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"goal\":\"" + longGoal + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("显式指定 period 优先于目标文本：不传 goal 周期识别（如『看看经营』默认近30天，请求 period=last_7_days 则以请求为准）")
    void explicitPeriodOverridesGoalText() {
        InsightDtos.AgentRunReq r = req("看看经营情况");
        r.setPeriod("last_7_days");
        InsightDtos.AgentRunVO vo = agentService.run(ctx(9001L, "ALL"), r);

        assertThat(vo.getPeriodKey()).isEqualTo("last_7_days");
        assertThat(vo.getReport().getPeriodKey()).isEqualTo("last_7_days");
        InsightPeriod p = InsightPeriod.resolve("last_7_days");
        verify(tradeFeignClient, times(1)).insightReport(1L, p.getFrom().toString(), p.getTo().toString(), "ALL", null, null);
    }
}
