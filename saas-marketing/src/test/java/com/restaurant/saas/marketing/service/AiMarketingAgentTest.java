package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.dto.AiDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 营销 Agent 多步执行集成测试（CI 临时 MySQL 实例 + Flyway，Mock 会员分群 Feign；未配置 AI → 内置规则多步规划）：
 * 简单活动（校验→创建→启用/草稿→回查）、定向发券全链路（校验→建分群刷新快照→预览→建券模板并启用→建定向活动→启用→执行→查结果）、
 * 分群 0 人中止、草稿不执行、券面/分群条件解析、目标校验与未登录/MockMvc 接口。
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
class AiMarketingAgentTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private AiMarketingAgentService agentService;
    @Autowired
    private CampaignService campaignService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private MemberFeignClient memberFeignClient;

    @Value("${saas.internal.token:${INTERNAL_TOKEN:saas-internal-demo-token}}")
    private String internalToken;

    @BeforeEach
    void setUpMocks() {
        MemberApiDtos.SegmentCreateResult created = new MemberApiDtos.SegmentCreateResult();
        created.setSegmentId(901L);
        created.setCount(2);
        doReturn(created).when(memberFeignClient).createSegment(any(MemberApiDtos.SegmentCreateReq.class));

        MemberApiDtos.SegmentPreviewResult pv = new MemberApiDtos.SegmentPreviewResult();
        pv.setCount(2);
        pv.setSample(Arrays.asList(1001L, 1002L));
        doReturn(pv).when(memberFeignClient).segmentPreview(any(MemberApiDtos.SegmentPreviewReq.class));

        MemberApiDtos.SegmentMembers page1 = new MemberApiDtos.SegmentMembers();
        page1.setTotal(2);
        page1.setMemberIds(new ArrayList<>(Arrays.asList(1001L, 1002L)));
        MemberApiDtos.SegmentMembers empty = new MemberApiDtos.SegmentMembers();
        empty.setTotal(0);
        empty.setMemberIds(new ArrayList<>());
        when(memberFeignClient.segmentMembers(eq(901L), eq(1L), anyInt(), anyInt()))
                .thenAnswer(inv -> ((Integer) inv.getArgument(2)) == 1 ? page1 : empty);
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

    private List<String> toolsOf(AiDtos.AgentRunVO vo) {
        List<String> out = new ArrayList<>();
        for (AiDtos.AgentStepVO s : vo.getSteps()) {
            if (s.getTool() != null) out.add(s.getTool());
        }
        return out;
    }

    private Map<String, Object> activityRow(long id) {
        return jdbc.queryForMap("SELECT * FROM mkt_activity WHERE id = ?", id);
    }

    private String str(Map<String, Object> row, String col) {
        Object v = row.get(col);
        return v == null ? null : String.valueOf(v);
    }

    private long num(Map<String, Object> row, String col) {
        Object v = row.get(col);
        return v == null ? 0L : ((Number) v).longValue();
    }

    // ===================== 简单活动 =====================

    @Test
    @DisplayName("一句话创建并启用满减活动：校验→创建→启用→回查，轨迹完整且活动 ENABLED")
    void simpleActivityCreateAndEnable() {
        LocalDate today = LocalDate.now();
        AiDtos.AgentRunVO vo = run("创建一个满100减20的活动并启用，明天开始，持续7天");
        assertThat(vo.getSource()).isEqualTo("AGENT_RULE");
        assertThat(vo.getSourceLabel()).contains("未配置 AI_API_KEY");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getStepCount()).isEqualTo(vo.getSteps().size()).isGreaterThanOrEqualTo(5);
        assertThat(vo.getTotalElapsedMs()).isGreaterThanOrEqualTo(0);
        assertThat(vo.getSuggestions()).hasSize(4);

        List<String> tools = toolsOf(vo);
        assertThat(tools).containsExactly("validate_activity_rule", "create_activity", "enable_activity", "get_activity");
        // 第一步为规划说明
        assertThat(vo.getSteps().get(0).getThought()).contains("识别为活动创建").contains("满100减20");
        // 每步工具调用都有结果与耗时
        for (AiDtos.AgentStepVO s : vo.getSteps()) {
            if (s.getTool() != null) {
                assertThat(s.getOk()).isTrue();
                assertThat(s.getResult()).isNotBlank();
                assertThat(s.getArgs()).isNotNull();
                assertThat(s.getElapsedMs()).isGreaterThanOrEqualTo(0);
            }
        }

        assertThat(vo.getActivityIds()).hasSize(1);
        long id = vo.getActivityIds().get(0);
        Map<String, Object> row = activityRow(id);
        assertThat(str(row, "ACTIVITY_TYPE")).isEqualTo("ORDER_FULL_REDUCE");
        assertThat(str(row, "STATUS")).isEqualTo("ENABLED");
        assertThat(str(row, "NAME")).isEqualTo("满100减20");
        JsonNode rule = readJson(str(row, "RULE_JSON"));
        assertThat(rule.path("thresholdAmount").decimalValue()).isEqualByComparingTo("100");
        assertThat(rule.path("reduceAmount").decimalValue()).isEqualByComparingTo("20");

        assertThat(vo.getReply()).contains("创建并启用活动 #" + id).contains("满100减20").contains("ENABLED")
                .contains(today.plusDays(1) + " 00:00:00").contains(today.plusDays(7) + " 23:59:59");
    }

    @Test
    @DisplayName("未说启用的目标只创建草稿：轨迹 validate→create→get，状态 DRAFT")
    void simpleActivityDraftOnly() {
        AiDtos.AgentRunVO vo = run("满200打8.5折，本周有效");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(toolsOf(vo)).containsExactly("validate_activity_rule", "create_activity", "get_activity");
        assertThat(vo.getActivityIds()).hasSize(1);
        Map<String, Object> row = activityRow(vo.getActivityIds().get(0));
        assertThat(str(row, "ACTIVITY_TYPE")).isEqualTo("ORDER_FULL_DISCOUNT");
        assertThat(str(row, "STATUS")).isEqualTo("DRAFT");
        assertThat(readJson(str(row, "RULE_JSON")).path("discountRate").decimalValue()).isEqualByComparingTo("0.85");
        assertThat(vo.getReply()).contains("草稿").contains("DRAFT").contains("如需上线");
    }

    // ===================== 定向发券全链路 =====================

    @Test
    @DisplayName("一句话定向发券并执行：建分群→预览→建券模板并启用→建定向活动→启用→执行→查结果")
    void campaignFullFlow() {
        LocalDate today = LocalDate.now();
        AiDtos.AgentRunVO vo = run("给全部会员发一张满100减20的券，明天开始持续7天，直接执行并告诉我结果");
        assertThat(vo.getSource()).isEqualTo("AGENT_RULE");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(toolsOf(vo)).containsExactly(
                "validate_activity_rule", "create_segment", "preview_segment",
                "create_activity", "create_activity", "enable_activity",
                "execute_campaign", "query_campaign_result");
        assertThat(vo.getSteps().get(0).getThought()).contains("定向发券").contains("全部会员").contains("满100减20券");

        // 分群创建参数（默认全部会员 level>=1）
        ArgumentCaptor<MemberApiDtos.SegmentCreateReq> cap = ArgumentCaptor.forClass(MemberApiDtos.SegmentCreateReq.class);
        verify(memberFeignClient, times(1)).createSegment(cap.capture());
        MemberApiDtos.SegmentCreateReq sreq = cap.getValue();
        assertThat(sreq.getTenantId()).isEqualTo(1L);
        assertThat(sreq.getOperatorId()).isEqualTo(9001L);
        assertThat(sreq.getDataScope()).isEqualTo("ALL");
        assertThat(sreq.getName()).isEqualTo("AI·全部会员");
        assertThat(sreq.getRuleJson().path("and").get(0).path("field").asText()).isEqualTo("level");
        assertThat(sreq.getRuleJson().path("and").get(0).path("op").asText()).isEqualTo(">=");
        assertThat(sreq.getRuleJson().path("and").get(0).path("value").asInt()).isEqualTo(1);

        assertThat(vo.getSegmentId()).isEqualTo(901L);
        assertThat(vo.getSegmentCount()).isEqualTo(2);
        assertThat(vo.getActivityIds()).hasSize(2);
        long templateId = vo.getActivityIds().get(0);
        long campaignId = vo.getActivityIds().get(1);

        // 券模板：COUPON、ENABLED、FIXED 满100减20、限领 1、30 天
        Map<String, Object> tpl = activityRow(templateId);
        assertThat(str(tpl, "ACTIVITY_TYPE")).isEqualTo("COUPON");
        assertThat(str(tpl, "STATUS")).isEqualTo("ENABLED");
        assertThat(str(tpl, "NAME")).isEqualTo("满100减20券");
        JsonNode tplRule = readJson(str(tpl, "RULE_JSON"));
        assertThat(tplRule.path("couponType").asText()).isEqualTo("FIXED");
        assertThat(tplRule.path("thresholdAmount").decimalValue()).isEqualByComparingTo("100");
        assertThat(tplRule.path("discountAmount").decimalValue()).isEqualByComparingTo("20");
        assertThat(tplRule.path("validType").asText()).isEqualTo("DAYS_AFTER_GRANT");
        assertThat(tplRule.path("validDays").asInt()).isEqualTo(30);
        assertThat(tplRule.path("perMemberLimit").asInt()).isEqualTo(1);

        // 定向发券活动：COUPON_DIRECTED、ENABLED、规则指向分群与券模板
        Map<String, Object> camp = activityRow(campaignId);
        assertThat(str(camp, "ACTIVITY_TYPE")).isEqualTo("COUPON_DIRECTED");
        assertThat(str(camp, "STATUS")).isEqualTo("ENABLED");
        assertThat(str(camp, "NAME")).isEqualTo("AI·定向发券·满100减20券");
        JsonNode cRule = readJson(str(camp, "RULE_JSON"));
        assertThat(cRule.path("segmentId").asLong()).isEqualTo(901L);
        assertThat(cRule.path("couponActivityId").asLong()).isEqualTo(templateId);
        assertThat(cRule.path("qty").asInt()).isEqualTo(1);
        assertThat(cRule.path("skipGranted").asBoolean()).isTrue();
        assertThat(cRule.path("channel").asText()).isEqualTo("SITE");

        // 执行结果：2 名会员各得 1 张 CAMPAIGN 券，明细 2 条 SENT
        Integer instCnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mkt_coupon_instance WHERE activity_id = ? AND grant_type = 'CAMPAIGN'",
                Integer.class, templateId);
        assertThat(instCnt).isEqualTo(2);
        Integer joinCnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mkt_activity_join WHERE activity_id = ? AND status = 'SENT'",
                Integer.class, campaignId);
        assertThat(joinCnt).isEqualTo(2);
        Integer memberCnt = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT member_id) FROM mkt_coupon_instance WHERE activity_id = ? AND member_id IN (1001,1002)",
                Integer.class, templateId);
        assertThat(memberCnt).isEqualTo(2);
        // 查询结果与执行汇总一致
        assertThat(vo.getCampaignTotal()).isEqualTo(2);
        assertThat(vo.getCampaignSent()).isEqualTo(2);
        assertThat(vo.getCampaignSkipped()).isZero();
        assertThat(vo.getCampaignFailed()).isZero();

        assertThat(vo.getReply()).contains("创建分群「AI·全部会员」#901（命中 2 人）")
                .contains("创建并启用券模板「满100减20券」#" + templateId)
                .contains("创建定向发券活动「AI·定向发券·满100减20券」#" + campaignId).contains("并启用")
                .contains("执行结果：目标 2 人，已发券 2 人，跳过 0 人，失败 0 人")
                .contains(today.plusDays(1) + " 00:00:00");
        // 回查接口确实可查到执行明细汇总
        assertThat(campaignService.members(ctx(), campaignId, 1, 10, null).getTotal()).isEqualTo(2);
    }

    @Test
    @DisplayName("分群命中 0 人：只建分群并说明，不创建券模板与活动")
    void campaignNoMembersStops() {
        Integer beforeCoupon = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON'", Integer.class);
        Integer beforeDirected = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON_DIRECTED'", Integer.class);
        MemberApiDtos.SegmentCreateResult empty = new MemberApiDtos.SegmentCreateResult();
        empty.setSegmentId(902L);
        empty.setCount(0);
        doReturn(empty).when(memberFeignClient).createSegment(any(MemberApiDtos.SegmentCreateReq.class));

        AiDtos.AgentRunVO vo = run("给沉睡会员发无门槛5元券并执行");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(toolsOf(vo)).containsExactly("validate_activity_rule", "create_segment");
        assertThat(vo.getSegmentId()).isEqualTo(902L);
        assertThat(vo.getSegmentCount()).isZero();
        assertThat(vo.getActivityIds()).isEmpty();
        assertThat(vo.getReply()).contains("命中 0 人").contains("未继续创建");
        // 券面与分群条件解析正确（无门槛5元券 / 沉睡 30 天）
        ArgumentCaptor<MemberApiDtos.SegmentCreateReq> cap = ArgumentCaptor.forClass(MemberApiDtos.SegmentCreateReq.class);
        verify(memberFeignClient, times(1)).createSegment(cap.capture());
        assertThat(cap.getValue().getName()).contains("沉睡会员");
        JsonNode cond = cap.getValue().getRuleJson().path("and").get(0);
        assertThat(cond.path("field").asText()).isEqualTo("last_order_days");
        assertThat(cond.path("value").asInt()).isEqualTo(30);
        JsonNode vArgsRule = MAPPER.valueToTree(vo.getSteps().get(1).getArgs());
        assertThat(vArgsRule.path("activityType").asText()).isEqualTo("COUPON");
        assertThat(vArgsRule.path("ruleJson").path("couponType").asText()).isEqualTo("NO_THRESHOLD");
        assertThat(vArgsRule.path("ruleJson").path("discountAmount").decimalValue()).isEqualByComparingTo("5");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON'", Integer.class)).isEqualTo(beforeCoupon);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON_DIRECTED'", Integer.class)).isEqualTo(beforeDirected);
    }

    @Test
    @DisplayName("只创建草稿不执行：等级2以上 + 满200打8.5折券 → 建分群、建券模板、建定向活动草稿（不启用不执行）")
    void campaignDraftOnly() {
        AiDtos.AgentRunVO vo = run("给等级2以上会员发满200打8.5折的券，只创建草稿，不要执行");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(toolsOf(vo)).containsExactly("validate_activity_rule", "create_segment", "preview_segment",
                "create_activity", "create_activity");
        assertThat(vo.getActivityIds()).hasSize(2);
        long templateId = vo.getActivityIds().get(0);
        long campaignId = vo.getActivityIds().get(1);

        JsonNode tplRule = readJson(str(activityRow(templateId), "RULE_JSON"));
        assertThat(tplRule.path("couponType").asText()).isEqualTo("PERCENT");
        assertThat(tplRule.path("thresholdAmount").decimalValue()).isEqualByComparingTo("200");
        assertThat(tplRule.path("discountRate").decimalValue()).isEqualByComparingTo("0.85");
        assertThat(str(activityRow(templateId), "NAME")).isEqualTo("满200打8.5折券");
        assertThat(str(activityRow(templateId), "STATUS")).isEqualTo("ENABLED");

        Map<String, Object> camp = activityRow(campaignId);
        assertThat(str(camp, "STATUS")).isEqualTo("DRAFT");
        assertThat(str(camp, "ACTIVITY_TYPE")).isEqualTo("COUPON_DIRECTED");
        Integer joins = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity_join WHERE activity_id = ?", Integer.class, campaignId);
        assertThat(joins).isZero();
        assertThat(vo.getCampaignTotal()).isNull();
        assertThat(vo.getReply()).contains("（草稿）").doesNotContain("执行结果");

        ArgumentCaptor<MemberApiDtos.SegmentCreateReq> cap = ArgumentCaptor.forClass(MemberApiDtos.SegmentCreateReq.class);
        verify(memberFeignClient, times(1)).createSegment(cap.capture());
        assertThat(cap.getValue().getName()).contains("等级≥2");
        assertThat(cap.getValue().getRuleJson().path("and").get(0).path("value").asInt()).isEqualTo(2);
    }

    // ===================== 目标校验 / 异常 =====================

    @Test
    @DisplayName("未识别目标与规则非法：给出原因与示例，不产生副作用；空/超长目标 40001")
    void invalidGoalsAndValidation() {
        AiDtos.AgentRunVO unknown = run("随便聊聊");
        assertThat(unknown.isSuccess()).isFalse();
        assertThat(unknown.getSteps()).hasSize(1);
        assertThat(unknown.getSteps().get(0).getThought()).contains("未能识别");
        assertThat(unknown.getReply()).contains("没有理解");
        assertThat(unknown.getSuggestions()).isNotEmpty();

        AiDtos.AgentRunVO badRule = run("满100减200");
        assertThat(badRule.isSuccess()).isFalse();
        assertThat(badRule.getReply()).contains("reduceAmount 不能大于 thresholdAmount");
        assertThat(badRule.getActivityIds()).isEmpty();

        AiDtos.AgentRunReq blank = new AiDtos.AgentRunReq();
        blank.setGoal("  ");
        BizException e1 = catchThrowableOfType(() -> agentService.run(ctx(), blank), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        AiDtos.AgentRunReq tooLong = new AiDtos.AgentRunReq();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 301; i++) sb.append('目');
        tooLong.setGoal(sb.toString());
        BizException e2 = catchThrowableOfType(() -> agentService.run(ctx(), tooLong), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e2.getMessage()).contains("300");
    }

    @Test
    @DisplayName("MockMvc：POST /api/marketing/ai/agent/run 返回轨迹与结果；无登录上下文 401/40101")
    void mockMvcEndpoint() throws Exception {
        mockMvc.perform(post("/api/marketing/ai/agent/run")
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"goal\":\"创建一个满100减20的活动并启用\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.source").value("AGENT_RULE"))
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.reply").isNotEmpty())
                .andExpect(jsonPath("$.data.stepCount").isNumber())
                .andExpect(jsonPath("$.data.steps").isArray())
                .andExpect(jsonPath("$.data.steps[0].thought").isNotEmpty())
                .andExpect(jsonPath("$.data.activityIds").isArray());

        mockMvc.perform(post("/api/marketing/ai/agent/run")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"goal\":\"随便\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    private JsonNode readJson(String raw) {
        try {
            return MAPPER.readTree(raw);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("门店账号运行发券 Agent 透传 dataScope=STORE，建分群被拒后停止，不创建券模板/活动")
    void storeManagerAgentCannotCreateTenantSegment() {
        UserContext store = new UserContext();
        store.setTenantId(1L);
        store.setUserId(3L);
        store.setDataScope("STORE");
        store.setStoreIds(new ArrayList<>(Arrays.asList(101L)));
        doThrow(new BizException(ErrorCode.FORBIDDEN, "门店店长不可管理租户级分群"))
                .when(memberFeignClient).createSegment(any(MemberApiDtos.SegmentCreateReq.class));
        Integer beforeCoupon = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON'", Integer.class);
        Integer beforeDirected = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON_DIRECTED'", Integer.class);

        AiDtos.AgentRunReq req = new AiDtos.AgentRunReq();
        req.setGoal("给全部会员发一张满50减10的券并执行");
        AiDtos.AgentRunVO vo = agentService.run(store, req);

        assertThat(vo.isSuccess()).isFalse();
        assertThat(toolsOf(vo)).containsExactly("validate_activity_rule", "create_segment");
        assertThat(vo.getActivityIds()).isEmpty();
        assertThat(vo.getReply()).contains("创建分群失败").contains("门店店长不可管理租户级分群");
        ArgumentCaptor<MemberApiDtos.SegmentCreateReq> cap = ArgumentCaptor.forClass(MemberApiDtos.SegmentCreateReq.class);
        verify(memberFeignClient, times(1)).createSegment(cap.capture());
        assertThat(cap.getValue().getDataScope()).isEqualTo("STORE");
        assertThat(cap.getValue().getStoreIds()).containsExactly(101L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON'", Integer.class)).isEqualTo(beforeCoupon);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE tenant_id=1 AND activity_type='COUPON_DIRECTED'", Integer.class)).isEqualTo(beforeDirected);
    }

    @Test
    @DisplayName("内部接口：经营参谋转交执行 /internal/marketing/ai/agent/run 带上操作人数据范围；缺内部令牌被 403 拦截")
    void internalAgentRunEndpoint() throws Exception {
        mockMvc.perform(post("/internal/marketing/ai/agent/run")
                        .header("X-Internal-Token", internalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"userId\":9001,\"username\":\"chain_admin\",\"dataScope\":\"ALL\","
                                + "\"goal\":\"创建一个满100减20的活动并启用，明天开始，持续7天\",\"idempotencyKey\":\"insight-it-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").isNumber())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.source").value("AGENT_RULE"))
                .andExpect(jsonPath("$.goal").value("创建一个满100减20的活动并启用，明天开始，持续7天"))
                .andExpect(jsonPath("$.reply").isNotEmpty())
                .andExpect(jsonPath("$.steps").isArray());

        mockMvc.perform(post("/internal/marketing/ai/agent/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"userId\":9001,\"dataScope\":\"ALL\",\"goal\":\"创建一个满100减20的活动并启用\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(post("/internal/marketing/ai/agent/run")
                        .header("X-Internal-Token", internalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"userId\":9001,\"dataScope\":\"ALL\",\"goal\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
    }
}
