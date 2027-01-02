package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.dto.AiDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI 营销活动助手集成测试（CI 临时 MySQL 实例 + Flyway；未配置 AI_API_KEY → 内置规则解析模式）：
 * 自然语言 → 活动草案（类型/规则/时间窗/校验）、确认创建（草稿/创建并启用/启用失败保留草稿）、
 * 参数与规则校验错误、不支持的玩法提示、MockMvc 接口与未登录拦截。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class AiActivityAssistantTest {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private AiActivityAssistantService assistantService;
    @Autowired
    private ActivityService activityService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OrgFeignClient orgFeignClient;

    @BeforeEach
    void stubOrg() {
        OrgStoreDTO store101 = new OrgStoreDTO();
        store101.setId(101L);
        store101.setTenantId(1L);
        store101.setBrandId(1L);
        store101.setName("西湖店");
        when(orgFeignClient.getStore(101L)).thenReturn(store101);
    }

    private UserContext ctx() {
        UserContext c = new UserContext();
        c.setTenantId(1L);
        c.setUserId(9001L);
        c.setUsername("chain_admin");
        c.setDataScope("ALL");
        return c;
    }

    private AiDtos.ActivityDraftVO draft(String text) {
        AiDtos.ActivityAssistantReq req = new AiDtos.ActivityAssistantReq();
        req.setText(text);
        return assistantService.draft(ctx(), req);
    }

    private AiDtos.ActivityConfirmReq confirmReq(AiDtos.ActivityDraftVO d, boolean enable) {
        AiDtos.ActivityConfirmReq r = new AiDtos.ActivityConfirmReq();
        r.setActivityType(d.getActivityType());
        r.setName(d.getName());
        r.setDescription(d.getDescription());
        r.setScopeType(d.getScopeType());
        r.setRuleJson(d.getRuleJson());
        r.setStartTime(d.getStartTime());
        r.setEndTime(d.getEndTime());
        r.setEnable(enable);
        return r;
    }

    // ===================== 草案解析 =====================

    @Test
    @DisplayName("满100减20，明天开始，持续7天 → ORDER_FULL_REDUCE + 时间窗正确")
    void draftFullReduceWithTimeWindow() {
        LocalDate today = LocalDate.now();
        AiDtos.ActivityDraftVO d = draft("满100减20，明天开始，持续7天");
        assertThat(d.isValid()).isTrue();
        assertThat(d.getSource()).isEqualTo("RULE");
        assertThat(d.getSourceLabel()).contains("未配置 AI_API_KEY");
        assertThat(d.getActivityType()).isEqualTo("ORDER_FULL_REDUCE");
        assertThat(d.getActivityTypeName()).isEqualTo("满额立减");
        assertThat(d.getName()).isEqualTo("满100减20");
        assertThat(d.getScopeType()).isEqualTo("TENANT");
        assertThat(d.getRuleJson().path("thresholdAmount").decimalValue()).isEqualByComparingTo("100");
        assertThat(d.getRuleJson().path("reduceAmount").decimalValue()).isEqualByComparingTo("20");
        assertThat(d.getStartTime()).isEqualTo(today.plusDays(1).atStartOfDay());
        assertThat(d.getEndTime()).isEqualTo(today.plusDays(7).atTime(23, 59, 59));
        assertThat(d.getReply()).contains("满额立减").contains("满100减20");
        assertThat(d.getWarnings()).isEmpty();
        assertThat(d.getSuggestions()).isEmpty();
    }

    @Test
    @DisplayName("满200打8.5折，本周有效 → ORDER_FULL_DISCOUNT + 本周日截止")
    void draftFullDiscount() {
        AiDtos.ActivityDraftVO d = draft("满200打8.5折，本周有效");
        assertThat(d.isValid()).isTrue();
        assertThat(d.getActivityType()).isEqualTo("ORDER_FULL_DISCOUNT");
        assertThat(d.getRuleJson().path("thresholdAmount").decimalValue()).isEqualByComparingTo("200");
        assertThat(d.getRuleJson().path("discountRate").decimalValue()).isEqualByComparingTo("0.85");
        assertThat(d.getName()).isEqualTo("满200打8.5折");
        LocalDate sunday = LocalDate.now().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        assertThat(d.getEndTime()).isEqualTo(sunday.atTime(23, 59, 59));
    }

    @Test
    @DisplayName("第N份 / 满量系列：第二份半价、第三份减5元、买2件减10元、2件50元、满3件8折")
    void draftNthAndQty() {
        AiDtos.ActivityDraftVO half = draft("第二份半价");
        assertThat(half.isValid()).isTrue();
        assertThat(half.getActivityType()).isEqualTo("NTH_DISCOUNT");
        assertThat(half.getRuleJson().path("n").asInt()).isEqualTo(2);
        assertThat(half.getRuleJson().path("discountRate").decimalValue()).isEqualByComparingTo("0.50");
        assertThat(half.getName()).isEqualTo("第2份半价");

        AiDtos.ActivityDraftVO nthReduce = draft("第三份减5元");
        assertThat(nthReduce.isValid()).isTrue();
        assertThat(nthReduce.getActivityType()).isEqualTo("NTH_REDUCE");
        assertThat(nthReduce.getRuleJson().path("n").asInt()).isEqualTo(3);
        assertThat(nthReduce.getRuleJson().path("reduceAmount").decimalValue()).isEqualByComparingTo("5");

        AiDtos.ActivityDraftVO qtyReduce = draft("买2件减10元");
        assertThat(qtyReduce.getActivityType()).isEqualTo("QTY_REDUCE");
        assertThat(qtyReduce.getRuleJson().path("qty").asInt()).isEqualTo(2);
        assertThat(qtyReduce.getRuleJson().path("reduceAmount").decimalValue()).isEqualByComparingTo("10");
        assertThat(qtyReduce.getName()).isEqualTo("满2件减10元");

        AiDtos.ActivityDraftVO bundle = draft("2件50元");
        assertThat(bundle.isValid()).isTrue();
        assertThat(bundle.getActivityType()).isEqualTo("QTY_BUNDLE_PRICE");
        assertThat(bundle.getRuleJson().path("qty").asInt()).isEqualTo(2);
        assertThat(bundle.getRuleJson().path("bundlePrice").decimalValue()).isEqualByComparingTo("50");

        AiDtos.ActivityDraftVO qtyDiscount = draft("满3件8折");
        assertThat(qtyDiscount.getActivityType()).isEqualTo("QTY_DISCOUNT");
        assertThat(qtyDiscount.getRuleJson().path("qty").asInt()).isEqualTo(3);
        assertThat(qtyDiscount.getRuleJson().path("discountRate").decimalValue()).isEqualByComparingTo("0.80");
    }

    @Test
    @DisplayName("充值满赠 / 固定档（中文数字与多档）：充值满200送30、充值一百送二十")
    void draftTopup() {
        AiDtos.ActivityDraftVO full = draft("充值满200送30");
        assertThat(full.isValid()).isTrue();
        assertThat(full.getActivityType()).isEqualTo("TOPUP_FULL_GIFT");
        assertThat(full.getRuleJson().path("thresholdAmount").decimalValue()).isEqualByComparingTo("200");
        assertThat(full.getRuleJson().path("giftAmount").decimalValue()).isEqualByComparingTo("30");
        assertThat(full.getRuleJson().path("giftPoints").asInt()).isZero();
        assertThat(full.getName()).isEqualTo("充值满200送30元");

        AiDtos.ActivityDraftVO fixed = draft("充值100送20，500送120");
        assertThat(fixed.isValid()).isTrue();
        assertThat(fixed.getActivityType()).isEqualTo("TOPUP_FIXED_GIFT");
        JsonNode tiers = fixed.getRuleJson().path("tiers");
        assertThat(tiers.size()).isEqualTo(2);
        assertThat(tiers.get(0).path("payAmount").decimalValue()).isEqualByComparingTo("100");
        assertThat(tiers.get(0).path("giftAmount").decimalValue()).isEqualByComparingTo("20");
        assertThat(tiers.get(1).path("payAmount").decimalValue()).isEqualByComparingTo("500");
        assertThat(tiers.get(1).path("giftAmount").decimalValue()).isEqualByComparingTo("120");
        assertThat(fixed.getName()).isEqualTo("充值2档赠送");

        AiDtos.ActivityDraftVO cn = draft("充值一百送二十");
        assertThat(cn.isValid()).isTrue();
        assertThat(cn.getRuleJson().path("tiers").get(0).path("payAmount").decimalValue()).isEqualByComparingTo("100");
        assertThat(cn.getRuleJson().path("tiers").get(0).path("giftAmount").decimalValue()).isEqualByComparingTo("20");
    }

    @Test
    @DisplayName("下单送积分/成长、满次送、满额送：ORDER_REWARD / ORDER_FULL_TIMES_REWARD / ORDER_FULL_AMOUNT_REWARD")
    void draftOrderRewards() {
        AiDtos.ActivityDraftVO perYuan = draft("下单每消费1元送2积分");
        assertThat(perYuan.isValid()).isTrue();
        assertThat(perYuan.getActivityType()).isEqualTo("ORDER_REWARD");
        assertThat(perYuan.getRuleJson().path("pointsPerYuan").asInt()).isEqualTo(2);
        assertThat(perYuan.getRuleJson().path("growthPerYuan").asInt()).isZero();

        AiDtos.ActivityDraftVO times = draft("满3单送50积分");
        assertThat(times.isValid()).isTrue();
        assertThat(times.getActivityType()).isEqualTo("ORDER_FULL_TIMES_REWARD");
        assertThat(times.getRuleJson().path("times").asInt()).isEqualTo(3);
        assertThat(times.getRuleJson().path("rewards").get(0).path("type").asText()).isEqualTo("POINT");
        assertThat(times.getRuleJson().path("rewards").get(0).path("points").asInt()).isEqualTo(50);

        AiDtos.ActivityDraftVO amount = draft("满100元送20成长值");
        assertThat(amount.isValid()).isTrue();
        assertThat(amount.getActivityType()).isEqualTo("ORDER_FULL_AMOUNT_REWARD");
        assertThat(amount.getRuleJson().path("thresholdAmount").decimalValue()).isEqualByComparingTo("100");
        assertThat(amount.getRuleJson().path("rewards").get(0).path("type").asText()).isEqualTo("GROWTH");
        assertThat(amount.getRuleJson().path("rewards").get(0).path("growth").asInt()).isEqualTo(20);
    }

    @Test
    @DisplayName("签到 / 新人 / 节日礼：triggerEvent 与 rewards 正确")
    void draftTriggerRewards() {
        AiDtos.ActivityDraftVO sign = draft("每天签到送10积分");
        assertThat(sign.isValid()).isTrue();
        assertThat(sign.getActivityType()).isEqualTo("SIGN_IN");
        assertThat(sign.getRuleJson().path("triggerEvent").asText()).isEqualTo("SIGN_IN");
        assertThat(sign.getRuleJson().path("oncePerMember").asBoolean()).isFalse();
        assertThat(sign.getRuleJson().path("rewards").get(0).path("type").asText()).isEqualTo("POINT");
        assertThat(sign.getRuleJson().path("rewards").get(0).path("points").asInt()).isEqualTo(10);

        AiDtos.ActivityDraftVO fresh = draft("新人有礼送50积分和10成长值");
        assertThat(fresh.isValid()).isTrue();
        assertThat(fresh.getActivityType()).isEqualTo("NEW_MEMBER_GIFT");
        assertThat(fresh.getRuleJson().path("triggerEvent").asText()).isEqualTo("REGISTER");
        assertThat(fresh.getRuleJson().path("oncePerMember").asBoolean()).isTrue();
        assertThat(fresh.getRuleJson().path("rewards").size()).isEqualTo(2);
        assertThat(fresh.getRuleJson().path("rewards").get(0).path("points").asInt()).isEqualTo(50);
        assertThat(fresh.getRuleJson().path("rewards").get(1).path("type").asText()).isEqualTo("GROWTH");
        assertThat(fresh.getRuleJson().path("rewards").get(1).path("growth").asInt()).isEqualTo(10);

        AiDtos.ActivityDraftVO festival = draft("圣诞有礼送20积分");
        assertThat(festival.isValid()).isTrue();
        assertThat(festival.getActivityType()).isEqualTo("FESTIVAL_GIFT");
        assertThat(festival.getRuleJson().path("date").asText()).isEqualTo("12-25");
        assertThat(festival.getRuleJson().path("rewards").get(0).path("points").asInt()).isEqualTo(20);

        AiDtos.ActivityDraftVO openCard = draft("开卡有礼送30积分");
        assertThat(openCard.getActivityType()).isEqualTo("OPEN_CARD_GIFT");
        assertThat(openCard.getRuleJson().path("triggerEvent").asText()).isEqualTo("OPEN_CARD");
    }

    @Test
    @DisplayName("支付立减 / 商品折扣 / 长期有效：PAY_IMMEDIATE_REDUCE、ITEM_DISCOUNT 与 1 年结束时间")
    void draftPaymentAndItemDiscount() {
        AiDtos.ActivityDraftVO pay = draft("支付满100减20");
        assertThat(pay.isValid()).isTrue();
        assertThat(pay.getActivityType()).isEqualTo("PAY_IMMEDIATE_REDUCE");
        assertThat(pay.getRuleJson().path("minAmount").decimalValue()).isEqualByComparingTo("100");
        assertThat(pay.getRuleJson().path("reduceAmount").decimalValue()).isEqualByComparingTo("20");

        AiDtos.ActivityDraftVO flatPay = draft("支付立减5元");
        assertThat(flatPay.isValid()).isTrue();
        assertThat(flatPay.getActivityType()).isEqualTo("PAY_IMMEDIATE_REDUCE");
        assertThat(flatPay.getRuleJson().path("minAmount").decimalValue()).isEqualByComparingTo("5");
        assertThat(flatPay.getRuleJson().path("reduceAmount").decimalValue()).isEqualByComparingTo("5");

        AiDtos.ActivityDraftVO item = draft("全场8.5折，长期有效");
        assertThat(item.isValid()).isTrue();
        assertThat(item.getActivityType()).isEqualTo("ITEM_DISCOUNT");
        assertThat(item.getRuleJson().path("discountRate").decimalValue()).isEqualByComparingTo("0.85");
        assertThat(item.getEndTime()).isEqualTo(item.getStartTime().toLocalDate().plusYears(1).atTime(23, 59, 59));
    }

    @Test
    @DisplayName("规则校验失败与不支持/未识别：满100减200、秒杀、随便聊聊；空/超长 40001")
    void draftValidationAndUnsupported() {
        AiDtos.ActivityDraftVO bad = draft("满100减200");
        assertThat(bad.isValid()).isFalse();
        assertThat(bad.getActivityType()).isEqualTo("ORDER_FULL_REDUCE");
        assertThat(bad.getError()).contains("reduceAmount 不能大于 thresholdAmount");
        assertThat(bad.getReply()).contains("规则校验未通过");
        assertThat(bad.getSuggestions()).isEmpty();

        AiDtos.ActivityDraftVO seckill = draft("做一个秒杀活动，全场五折");
        assertThat(seckill.isValid()).isFalse();
        assertThat(seckill.getError()).contains("秒杀").contains("手动创建");
        assertThat(seckill.getSuggestions()).isNotEmpty();

        AiDtos.ActivityDraftVO unknown = draft("随便聊聊天气");
        assertThat(unknown.isValid()).isFalse();
        assertThat(unknown.getError()).contains("没有理解");
        assertThat(unknown.getSuggestions()).hasSize(10);

        AiDtos.ActivityAssistantReq blank = new AiDtos.ActivityAssistantReq();
        blank.setText("   ");
        BizException e1 = catchThrowableOfType(() -> assistantService.draft(ctx(), blank), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        AiDtos.ActivityAssistantReq tooLong = new AiDtos.ActivityAssistantReq();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 301; i++) sb.append('a');
        tooLong.setText(sb.toString());
        BizException e2 = catchThrowableOfType(() -> assistantService.draft(ctx(), tooLong), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e2.getMessage()).contains("300");
    }

    // ===================== 确认创建 =====================

    @Test
    @DisplayName("确认创建：创建为草稿 → DRAFT；创建并启用 → ENABLED；活动可在列表查到")
    void createDraftAndEnabled() {
        AiDtos.ActivityDraftVO d1 = draft("满100减20，明天开始，持续7天");
        AiDtos.ActivityCreateResultVO r1 = assistantService.create(ctx(), confirmReq(d1, false));
        assertThat(r1.isEnabled()).isFalse();
        assertThat(r1.getActivity().getStatus()).isEqualTo("DRAFT");
        assertThat(r1.getActivity().getActivityType()).isEqualTo("ORDER_FULL_REDUCE");
        assertThat(r1.getActivity().getScopeType()).isEqualTo("TENANT");
        assertThat(r1.getActivity().getName()).isEqualTo("满100减20");
        assertThat(r1.getReply()).contains("草稿").contains(String.valueOf(r1.getActivity().getId()));
        Long id1 = r1.getActivity().getId();
        Integer c1 = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE id=? AND tenant_id=1 AND activity_type='ORDER_FULL_REDUCE' AND status='DRAFT'",
                Integer.class, id1);
        assertThat(c1).isEqualTo(1);

        AiDtos.ActivityDraftVO d2 = draft("充值满200送30");
        AiDtos.ActivityCreateResultVO r2 = assistantService.create(ctx(), confirmReq(d2, true));
        assertThat(r2.isEnabled()).isTrue();
        assertThat(r2.getEnableError()).isNull();
        assertThat(r2.getActivity().getStatus()).isEqualTo("ENABLED");
        assertThat(r2.getReply()).contains("已创建并启用");
        Long id2 = r2.getActivity().getId();
        assertThat(activityService.get(ctx(), id2).getStatus()).isEqualTo("ENABLED");
        assertThat(activityService.get(ctx(), id2).getRuleJson()).isNotNull();
    }

    @Test
    @DisplayName("确认创建参数校验：不支持类型/空名/空规则/时间倒置/规则非法均 40001")
    void createValidation() {
        AiDtos.ActivityDraftVO ok = draft("满100减20");

        AiDtos.ActivityConfirmReq unsupported = confirmReq(ok, false);
        unsupported.setActivityType("SECKILL");
        BizException e1 = catchThrowableOfType(() -> assistantService.create(ctx(), unsupported), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).contains("暂不支持");

        AiDtos.ActivityConfirmReq blankName = confirmReq(ok, false);
        blankName.setName("  ");
        BizException e2 = catchThrowableOfType(() -> assistantService.create(ctx(), blankName), BizException.class);
        assertThat(e2.getMessage()).contains("活动名称不能为空");

        AiDtos.ActivityConfirmReq longName = confirmReq(ok, false);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 61; i++) sb.append('名');
        longName.setName(sb.toString());
        BizException e3 = catchThrowableOfType(() -> assistantService.create(ctx(), longName), BizException.class);
        assertThat(e3.getMessage()).contains("60");

        AiDtos.ActivityConfirmReq noRule = confirmReq(ok, false);
        noRule.setRuleJson(null);
        BizException e4 = catchThrowableOfType(() -> assistantService.create(ctx(), noRule), BizException.class);
        assertThat(e4.getMessage()).contains("ruleJson");

        AiDtos.ActivityConfirmReq badTime = confirmReq(ok, false);
        badTime.setEndTime(badTime.getStartTime().minusHours(1));
        BizException e5 = catchThrowableOfType(() -> assistantService.create(ctx(), badTime), BizException.class);
        assertThat(e5.getMessage()).contains("startTime 必须早于 endTime");

        AiDtos.ActivityConfirmReq badRule = confirmReq(ok, false);
        badRule.setRuleJson(MAPPER.createObjectNode().put("thresholdAmount", 0).put("reduceAmount", 10));
        BizException e6 = catchThrowableOfType(() -> assistantService.create(ctx(), badRule), BizException.class);
        assertThat(e6.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e6.getMessage()).contains("thresholdAmount");
    }

    @Test
    @DisplayName("创建并启用：活动已过期 → 保留草稿并返回启用失败原因")
    void createEnableFailsKeepsDraft() {
        AiDtos.ActivityDraftVO ok = draft("满100减20");
        AiDtos.ActivityConfirmReq req = confirmReq(ok, true);
        req.setStartTime(LocalDateTime.now().minusDays(2));
        req.setEndTime(LocalDateTime.now().minusDays(1));
        AiDtos.ActivityCreateResultVO r = assistantService.create(ctx(), req);
        assertThat(r.isEnabled()).isFalse();
        assertThat(r.getEnableError()).contains("结束时间已过");
        assertThat(r.getActivity().getStatus()).isEqualTo("DRAFT");
        assertThat(r.getReply()).contains("启用失败");
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE id=? AND status='DRAFT'",
                Integer.class, r.getActivity().getId());
        assertThat(c).isEqualTo(1);
    }

    // ===================== MockMvc 接口 =====================

    @Test
    @DisplayName("接口：POST /api/marketing/ai/activity/draft 与 /create；无登录上下文 401/40101")
    void endpoints() throws Exception {
        String draftJson = mockMvc.perform(post("/api/marketing/ai/activity/draft")
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"满100减20，明天开始，持续7天\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.activityType").value("ORDER_FULL_REDUCE"))
                .andExpect(jsonPath("$.data.source").value("RULE"))
                .andExpect(jsonPath("$.data.startTime").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        JsonNode root = MAPPER.readTree(draftJson);
        JsonNode d = root.path("data");
        Map<String, Object> confirm = new LinkedHashMap<>();
        confirm.put("activityType", d.path("activityType").asText());
        confirm.put("name", d.path("name").asText());
        confirm.put("description", d.path("description").asText());
        confirm.put("scopeType", d.path("scopeType").asText());
        confirm.put("ruleJson", MAPPER.convertValue(d.path("ruleJson"), Map.class));
        confirm.put("startTime", d.path("startTime").asText());
        confirm.put("endTime", d.path("endTime").asText());
        confirm.put("enable", false);
        mockMvc.perform(post("/api/marketing/ai/activity/create")
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(confirm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.activity.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.activity.activityType").value("ORDER_FULL_REDUCE"));

        mockMvc.perform(post("/api/marketing/ai/activity/draft")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"满100减20\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    @DisplayName("门店账号（STORE）：草案默认范围为本店，确认创建落 STORE+本店 storeId")
    void storeManagerScopeDefaults() {
        UserContext store = new UserContext();
        store.setTenantId(1L);
        store.setUserId(3L);
        store.setUsername("store_mgr_101");
        store.setDataScope("STORE");
        store.setStoreIds(java.util.Collections.singletonList(101L));
        AiDtos.ActivityAssistantReq req = new AiDtos.ActivityAssistantReq();
        req.setText("满100减20，明天开始，持续7天");
        AiDtos.ActivityDraftVO d = assistantService.draft(store, req);
        assertThat(d.isValid()).isTrue();
        assertThat(d.getScopeType()).isEqualTo("STORE");
        AiDtos.ActivityCreateResultVO res = assistantService.create(store, confirmReq(d, false));
        assertThat(res.getActivity().getScopeType()).isEqualTo("STORE");
        assertThat(res.getActivity().getScopeId()).isEqualTo(101L);
    }
}
