package com.restaurant.saas.product.service;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.LlmException;
import com.restaurant.saas.product.dto.AiDtos;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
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
 * AI 智能客服 Agent（只读工具多步执行）集成测试（CI 临时 MySQL 实例 + Flyway，Mock 远端 Feign + LlmClient）：
 * 规则规划：搭配推荐、价格试算、门店 FAQ/问候、会员资料、会员券、订单查询、缺会员ID 引导；
 * 大模型 Function Calling 工具循环、失败无副作用降级规则、工具后中断不重跑；
 * 执行记录落库 ai_agent_run 与历史接口、参数/数据范围校验、MockMvc 接口与未登录拦截。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_product?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
@MockitoSettings(strictness = Strictness.LENIENT)
class AiOrderAgentTest {

    @Autowired
    private AiOrderAgentService agentService;
    @Autowired
    private AiOrderAgentRunService runLogService;
    @Autowired
    private ProductCache productCache;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private LlmClient llmClient;
    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;
    @MockBean
    private TradeFeignClient tradeFeignClient;

    @BeforeEach
    void resetFixtures() {
        doReturn(false).when(llmClient).isLlmAvailable();
        doReturn("deepseek-chat").when(llmClient).modelName();
        jdbc.update("DELETE FROM ai_agent_run");
        jdbc.update("DELETE FROM prod_sku");
        jdbc.update("DELETE FROM prod_product_store");
        jdbc.update("DELETE FROM prod_product");
        jdbc.update("DELETE FROM prod_category");
        jdbc.update("ALTER TABLE prod_category AUTO_INCREMENT = 100");
        jdbc.update("ALTER TABLE prod_product AUTO_INCREMENT = 1000");
        jdbc.update("ALTER TABLE prod_sku AUTO_INCREMENT = 1000");
        jdbc.update("ALTER TABLE prod_product_store AUTO_INCREMENT = 1000");
        jdbc.update("INSERT INTO prod_category (id, tenant_id, parent_id, name, sort, status) VALUES "
                + "(1,1,0,'招牌面食',1,1),(2,1,0,'饮品',2,1),(3,1,0,'特色米饭',3,1),(4,1,0,'小食',4,1)");
        jdbc.update("INSERT INTO prod_product (id, tenant_id, source, store_id, category_id, name, spec, unit, suggest_price, join_member_discount, status) VALUES "
                + "(501,1,'CHAIN',0,1,'招牌牛肉面','大份','份',32.00,1,1),"
                + "(504,1,'CHAIN',0,1,'番茄鸡蛋面','大份','份',22.00,1,1),"
                + "(505,1,'CHAIN',0,1,'老坛酸菜鱼面','大份','份',26.00,0,1),"
                + "(506,1,'CHAIN',0,1,'香辣牛肉拌面','大份','份',28.00,0,1),"
                + "(512,1,'CHAIN',0,3,'红烧牛肉饭','份','份',30.00,1,1),"
                + "(503,1,'STORE',101,2,'本店限定酸梅汤','400ml','杯',10.00,0,1),"
                + "(510,1,'CHAIN',0,2,'冰糖雪梨','400ml','杯',10.00,0,1),"
                + "(507,1,'CHAIN',0,4,'鲜肉小笼包','6只','份',18.00,0,1),"
                + "(508,1,'CHAIN',0,4,'凉拌黄瓜','份','份',10.00,0,1)");
        jdbc.update("INSERT INTO prod_product_store (tenant_id, store_id, product_id, sale_price, price_override, status, stock) VALUES "
                + "(1,101,501,28.00,1,1,100),(1,101,504,22.00,0,1,100),(1,101,505,26.00,0,1,100),"
                + "(1,101,506,28.00,0,1,100),(1,101,512,30.00,0,1,100),(1,101,503,10.00,0,1,100),"
                + "(1,101,510,10.00,0,1,200),(1,101,507,18.00,0,1,100),(1,101,508,10.00,0,1,100)");
        productCache.evictTenant(1L);
        productCache.evictTenant(2L);
        doReturn(store(101L, "味多多·西湖店", "杭州市西湖区文三路 1 号", "0571-88880001", "HZ-XH"))
                .when(orgFeignClient).getStore(101L);
        doReturn(store(102L, "味多多·滨江店", "杭州市滨江区江南大道 2 号", "", "HZ-BJ"))
                .when(orgFeignClient).getStore(102L);
        doReturn(null).when(orgFeignClient).getStore(999L);
    }

    private OrgStoreDTO store(Long id, String name, String address, String phone, String code) {
        OrgStoreDTO s = new OrgStoreDTO();
        s.setId(id);
        s.setTenantId(1L);
        s.setBrandId(1L);
        s.setName(name);
        s.setAddress(address);
        s.setContactPhone(phone);
        s.setCode(code);
        s.setStatus(1);
        return s;
    }

    private UserContext all() {
        return ctx("ALL", null);
    }

    private UserContext ctx(String scope, List<Long> storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(1L);
        c.setUserId(9001L);
        c.setDataScope(scope);
        c.setBrandId(1L);
        c.setStoreIds(storeIds);
        return c;
    }

    private AiDtos.OrderAgentVO ask(UserContext ctx, Long storeId, Long memberId, String message) {
        AiDtos.OrderAgentReq req = new AiDtos.OrderAgentReq();
        req.setStoreId(storeId);
        req.setMemberId(memberId);
        req.setMessage(message);
        return agentService.run(ctx, req);
    }

    private AiDtos.OrderAgentVO ask(String message) {
        return ask(all(), 101L, null, message);
    }

    private List<String> toolsOf(AiDtos.OrderAgentVO vo) {
        List<String> out = new ArrayList<>();
        for (AiDtos.OrderAgentStepVO s : vo.getSteps()) {
            if (s.getTool() != null) out.add(s.getTool());
        }
        return out;
    }

    // ===================== 规则规划（未配置大模型） =====================

    @Test
    @DisplayName("规则 Agent 搭配推荐：思考+recommend_combo 工具，2人预算100 合计 94.00，记录落库 ai_agent_run")
    void ruleRecommendComboAndPersistRun() {
        AiDtos.OrderAgentVO vo = ask("两个人吃，预算100以内推荐一下");
        assertThat(vo.getSource()).isEqualTo("AGENT_RULE");
        assertThat(vo.getSourceLabel()).contains("未配置 AI_API_KEY");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getStoreName()).isEqualTo("味多多·西湖店");
        assertThat(vo.getSuggestions()).hasSize(4);
        assertThat(vo.getStepCount()).isEqualTo(vo.getSteps().size()).isEqualTo(2);
        assertThat(vo.getSteps().get(0).getThought()).contains("点餐推荐").contains("2 人").contains("预算 100");
        assertThat(toolsOf(vo)).containsExactly("recommend_combo");
        AiDtos.OrderAgentStepVO toolStep = vo.getSteps().get(1);
        assertThat(toolStep.getOk()).isTrue();
        assertThat(toolStep.getArgs()).isNotNull();
        assertThat(toolStep.getElapsedMs()).isGreaterThanOrEqualTo(0);
        assertThat(toolStep.getResult()).contains("合计 ¥94.00");

        assertThat(vo.getRecommendations()).hasSize(3);
        assertThat(vo.getRecommendations().get(0).getName()).isEqualTo("招牌牛肉面");
        assertThat(vo.getRecommendations().get(0).getQty()).isEqualTo(2);
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("94.00");
        assertThat(vo.getReply()).contains("招牌牛肉面").contains("合计约 ¥94.00");

        // 执行记录落库
        assertThat(vo.getRunId()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run", Integer.class)).isEqualTo(1);
        java.util.Map<String, Object> row = jdbc.queryForMap("SELECT * FROM ai_agent_run WHERE id = ?", vo.getRunId());
        assertThat(row.get("AGENT_TYPE")).isEqualTo("ORDER_SERVICE");
        assertThat(((Number) row.get("SUCCESS")).intValue()).isEqualTo(1);
        assertThat(((Number) row.get("STEP_COUNT")).intValue()).isEqualTo(2);
        assertThat(String.valueOf(row.get("GOAL"))).isEqualTo("两个人吃，预算100以内推荐一下");
        assertThat(String.valueOf(row.get("STEPS_JSON"))).contains("recommend_combo");
    }

    @Test
    @DisplayName("规则 Agent 价格试算：识别商品与数量（2份招牌牛肉面 + 1杯酸梅汤简称）→ 合计 66.00")
    void ruleCalcOrderPrice() {
        AiDtos.OrderAgentVO vo = ask("帮我试算 2份招牌牛肉面 1杯本店限定酸梅汤 多少钱");
        assertThat(vo.getSource()).isEqualTo("AGENT_RULE");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(toolsOf(vo)).containsExactly("calc_order_price");
        assertThat(vo.getSteps().get(0).getThought()).contains("价格试算").contains("2 种商品");
        assertThat(vo.getSteps().get(1).getResult()).contains("试算 2 项共 3 件").contains("¥66.00");
        assertThat(vo.getRecommendations()).hasSize(2);
        assertThat(vo.getRecommendations().get(0).getProductId()).isEqualTo(501L);
        assertThat(vo.getRecommendations().get(0).getQty()).isEqualTo(2);
        assertThat(vo.getRecommendations().get(0).getSubtotal()).isEqualByComparingTo("56.00");
        assertThat(vo.getRecommendations().get(1).getProductId()).isEqualTo(503L);
        assertThat(vo.getRecommendations().get(1).getQty()).isEqualTo(1);
        assertThat(vo.getRecommendations().get(0).getReason()).isEqualTo("价格试算");
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("66.00");
        assertThat(vo.getReply()).contains("价格试算（2 项共 3 件）").contains("合计 ¥66.00").contains("参与会员折扣");

        // 消息里提到的商品不在在售菜单 → 试算失败并给出原因
        AiDtos.OrderAgentVO miss = ask("试算 2份佛跳墙多少钱");
        // 未识别到任何在售商品 → 走推荐兜底而非试算
        assertThat(toolsOf(miss)).contains("recommend_combo");
    }

    @Test
    @DisplayName("规则 Agent 门店 FAQ / 问候：门店咨询调用 get_store_info；问候仅思考步")
    void ruleStoreFaqAndGreeting() {
        AiDtos.OrderAgentVO faq = ask("门店地址在哪里？");
        assertThat(faq.isSuccess()).isTrue();
        assertThat(toolsOf(faq)).containsExactly("get_store_info");
        assertThat(faq.getRecommendations()).isEmpty();
        assertThat(faq.getTotalAmount()).isEqualByComparingTo("0");
        assertThat(faq.getReply()).contains("味多多·西湖店").contains("杭州市西湖区文三路 1 号").contains("0571-88880001");

        AiDtos.OrderAgentVO hello = ask("你好");
        assertThat(hello.isSuccess()).isTrue();
        assertThat(toolsOf(hello)).isEmpty();
        assertThat(hello.getStepCount()).isEqualTo(1);
        assertThat(hello.getSteps().get(0).getThought()).contains("问候");
        assertThat(hello.getReply()).contains("AI 点餐助手");
    }

    @Test
    @DisplayName("规则 Agent 会员券/会员资料：跨服务查询返回券面与可用张数；缺会员ID 时引导不调用工具")
    void ruleMemberCouponsAndInfo() {
        MemberApiDtos.MemberBrief m = new MemberApiDtos.MemberBrief();
        m.setId(1001L);
        m.setName("张小明");
        m.setPhoneMask("139****0301");
        m.setTierNo(2);
        m.setGrowth(360);
        m.setPoints(120);
        m.setBalance(new BigDecimal("88.50"));
        m.setStatus(1);
        doReturn(m).when(memberFeignClient).getMember(1001L, 1L);

        MarketingApiDtos.MemberCouponsResp resp = new MarketingApiDtos.MemberCouponsResp();
        resp.setMemberId(1001L);
        resp.setTotal(2);
        resp.setUsable(1);
        MarketingApiDtos.MemberCouponBrief c1 = new MarketingApiDtos.MemberCouponBrief();
        c1.setInstanceId(7001L);
        c1.setActivityId(100L);
        c1.setName("满100减20券");
        c1.setCouponType("FIXED");
        c1.setThresholdAmount(new BigDecimal("100"));
        c1.setDiscountAmount(new BigDecimal("20"));
        c1.setStatus("USABLE");
        c1.setValidTo(LocalDateTime.now().plusDays(7));
        MarketingApiDtos.MemberCouponBrief c2 = new MarketingApiDtos.MemberCouponBrief();
        c2.setInstanceId(7002L);
        c2.setActivityId(101L);
        c2.setName("满200打8.5折券");
        c2.setCouponType("PERCENT");
        c2.setThresholdAmount(new BigDecimal("200"));
        c2.setDiscountRate(new BigDecimal("0.85"));
        c2.setStatus("USED");
        resp.setCoupons(Arrays.asList(c1, c2));
        doReturn(resp).when(marketingFeignClient).memberCoupons(eq(1001L), eq(1L), eq("USABLE"), eq(10));

        // 消息里识别会员ID + 可用券
        AiDtos.OrderAgentVO coupons = ask("会员1001有哪些可用的券？");
        assertThat(coupons.isSuccess()).isTrue();
        assertThat(toolsOf(coupons)).containsExactly("list_member_coupons");
        assertThat(coupons.getSteps().get(1).getResult()).contains("共 2 张").contains("可用 1 张");
        assertThat(coupons.getReply()).contains("会员 #1001").contains("可用 1 张").contains("满100减20券")
                .contains("满100减20").doesNotContain("FIXED");
        verify(marketingFeignClient, times(1)).memberCoupons(eq(1001L), eq(1L), eq("USABLE"), eq(10));

        // 未在消息里给会员ID，也没在请求里带 → 不调用工具，引导提供会员ID
        AiDtos.OrderAgentVO noMember = ask("我的优惠券还有吗？");
        assertThat(noMember.isSuccess()).isFalse();
        assertThat(toolsOf(noMember)).isEmpty();
        assertThat(noMember.getReply()).contains("会员 ID");
        verify(marketingFeignClient, times(1)).memberCoupons(anyLong(), anyLong(), any(), any());

        // 请求体带 memberId + 查会员资料
        AiDtos.OrderAgentVO info = ask(all(), 101L, 1001L, "查一下会员的积分和余额");
        assertThat(info.isSuccess()).isTrue();
        assertThat(toolsOf(info)).containsExactly("get_member_info");
        assertThat(info.getReply()).contains("会员 #1001").contains("张小明").contains("139****0301")
                .contains("等级 2").contains("积分 120").contains("¥88.50");
        assertThat(info.getSteps().get(1).getResult()).contains("积分 120").contains("¥88.50");
    }

    @Test
    @DisplayName("规则 Agent 订单查询：按订单号跨服务查状态金额明细；不存在时工具失败并如实说明")
    void ruleQueryOrder() {
        TradeApiDtos.OrderBrief brief = new TradeApiDtos.OrderBrief();
        brief.setOrderNo("O2026121800010001");
        brief.setOrderType("NORMAL");
        brief.setStatus("PAID");
        brief.setStoreId(101L);
        brief.setMemberId(1001L);
        brief.setTotalAmount(new BigDecimal("94.00"));
        brief.setPromoAmount(new BigDecimal("0.00"));
        brief.setCouponAmount(new BigDecimal("0.00"));
        brief.setPointsAmount(new BigDecimal("0.00"));
        brief.setPayableAmount(new BigDecimal("94.00"));
        brief.setPaidAmount(new BigDecimal("94.00"));
        brief.setPaidTime(LocalDateTime.of(2026, 12, 18, 12, 30, 0));
        TradeApiDtos.OrderItemBrief item = new TradeApiDtos.OrderItemBrief();
        item.setProductName("招牌牛肉面");
        item.setSpec("大份");
        item.setQty(2);
        item.setFinalUnitPrice(new BigDecimal("28.00"));
        item.setAmount(new BigDecimal("56.00"));
        brief.setItems(Collections.singletonList(item));
        doReturn(brief).when(tradeFeignClient).orderBrief("O2026121800010001", 1L);
        doReturn(null).when(tradeFeignClient).orderBrief("O2026121899999999", 1L);

        AiDtos.OrderAgentVO vo = ask("帮我查一下订单 O2026121800010001 的状态");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(toolsOf(vo)).containsExactly("query_order");
        assertThat(vo.getSteps().get(0).getThought()).contains("订单查询").contains("O2026121800010001");
        assertThat(vo.getReply()).contains("订单 O2026121800010001").contains("状态 PAID").contains("应付 ¥94.00")
                .contains("已付 ¥94.00").contains("招牌牛肉面");
        assertThat(vo.getSteps().get(1).getResult()).contains("状态 PAID");
        verify(tradeFeignClient, times(1)).orderBrief("O2026121800010001", 1L);

        AiDtos.OrderAgentVO missing = ask("查订单 O2026121899999999 状态");
        assertThat(missing.isSuccess()).isFalse();
        assertThat(toolsOf(missing)).containsExactly("query_order");
        assertThat(missing.getSteps().get(1).getOk()).isFalse();
        assertThat(missing.getReply()).contains("O2026121899999999").contains("不存在");
    }

    // ===================== 工具数据范围 =====================

    @Test
    @DisplayName("门店 Agent 查他店会员券/资料/订单 → ok=false 不泄漏明细；本店正常；ALL/BRAND 受范围约束；storeId 越权仍 40301")
    void toolDataScope() {
        // 101 店范围可见会员 1001，102 店范围可见 1002，品牌范围可见两人
        doReturn(new ArrayList<>(Collections.singletonList(1001L)))
                .when(memberFeignClient).memberIdsByScope(1L, null, Collections.singletonList(101L), 5000);
        doReturn(new ArrayList<>(Collections.singletonList(1002L)))
                .when(memberFeignClient).memberIdsByScope(1L, null, Collections.singletonList(102L), 5000);
        doReturn(new ArrayList<>(Arrays.asList(1001L, 1002L)))
                .when(memberFeignClient).memberIdsByScope(1L, 1L, null, 5000);

        MemberApiDtos.MemberBrief m1001 = new MemberApiDtos.MemberBrief();
        m1001.setId(1001L);
        m1001.setName("张小明");
        m1001.setPhoneMask("139****0301");
        m1001.setTierNo(2);
        m1001.setGrowth(360);
        m1001.setPoints(120);
        m1001.setBalance(new BigDecimal("88.50"));
        m1001.setStatus(1);
        doReturn(m1001).when(memberFeignClient).getMember(1001L, 1L);
        doReturn(null).when(memberFeignClient).getMember(1002L, 2L);

        MarketingApiDtos.MemberCouponsResp ownCoupons = new MarketingApiDtos.MemberCouponsResp();
        ownCoupons.setMemberId(1001L);
        ownCoupons.setTotal(1);
        ownCoupons.setUsable(1);
        MarketingApiDtos.MemberCouponBrief c1 = new MarketingApiDtos.MemberCouponBrief();
        c1.setInstanceId(7001L);
        c1.setActivityId(100L);
        c1.setName("满100减20券");
        c1.setCouponType("FIXED");
        c1.setThresholdAmount(new BigDecimal("100"));
        c1.setDiscountAmount(new BigDecimal("20"));
        c1.setStatus("USABLE");
        ownCoupons.setCoupons(Collections.singletonList(c1));
        doReturn(ownCoupons).when(marketingFeignClient).memberCoupons(1001L, 1L, "USABLE", 10);

        TradeApiDtos.OrderBrief ownOrder = new TradeApiDtos.OrderBrief();
        ownOrder.setOrderNo("O2026122200000001");
        ownOrder.setOrderType("NORMAL");
        ownOrder.setStatus("PAID");
        ownOrder.setStoreId(101L);
        ownOrder.setMemberId(1001L);
        ownOrder.setTotalAmount(new BigDecimal("32.00"));
        ownOrder.setPromoAmount(BigDecimal.ZERO);
        ownOrder.setCouponAmount(BigDecimal.ZERO);
        ownOrder.setPointsAmount(BigDecimal.ZERO);
        ownOrder.setPayableAmount(new BigDecimal("32.00"));
        ownOrder.setPaidAmount(new BigDecimal("32.00"));
        ownOrder.setItems(Collections.emptyList());
        doReturn(ownOrder).when(tradeFeignClient).orderBrief("O2026122200000001", 1L);

        TradeApiDtos.OrderBrief otherOrder = new TradeApiDtos.OrderBrief();
        otherOrder.setOrderNo("O2026122200000002");
        otherOrder.setOrderType("NORMAL");
        otherOrder.setStatus("PAID");
        otherOrder.setStoreId(102L);
        otherOrder.setMemberId(1002L);
        otherOrder.setPayableAmount(new BigDecimal("66.00"));
        otherOrder.setPaidAmount(new BigDecimal("66.00"));
        TradeApiDtos.OrderItemBrief otherItem = new TradeApiDtos.OrderItemBrief();
        otherItem.setProductName("机密商品");
        otherItem.setQty(1);
        otherOrder.setItems(Collections.singletonList(otherItem));
        doReturn(otherOrder).when(tradeFeignClient).orderBrief("O2026122200000002", 1L);

        UserContext store101 = ctx("STORE", Collections.singletonList(101L));
        store101.setBrandId(1L);

        // 门店请求他店会员（请求体 memberId）→ 工具 ok=false，不调内部会员/券接口、不泄漏券明细
        AiDtos.OrderAgentVO infoDenied = ask(store101, 101L, 1002L, "查一下会员的积分和余额");
        assertThat(infoDenied.isSuccess()).isFalse();
        assertThat(toolsOf(infoDenied)).containsExactly("get_member_info");
        assertThat(infoDenied.getSteps().get(1).getOk()).isFalse();
        assertThat(infoDenied.getReply()).contains("该会员不在您的数据范围内").doesNotContain("积分");
        verify(memberFeignClient, never()).getMember(1002L, 1L);

        AiDtos.OrderAgentVO couponDenied = ask(store101, 101L, 1002L, "查一下这个会员的可用优惠券");
        assertThat(couponDenied.isSuccess()).isFalse();
        assertThat(toolsOf(couponDenied)).containsExactly("list_member_coupons");
        assertThat(couponDenied.getSteps().get(1).getOk()).isFalse();
        assertThat(couponDenied.getReply()).contains("该会员不在您的数据范围内").doesNotContain("满减").doesNotContain("券名称");
        verify(marketingFeignClient, never()).memberCoupons(eq(1002L), anyLong(), any(), anyInt());

        // 消息中提取会员 ID 同路径拒绝（不能只校验请求体 memberId）
        AiDtos.OrderAgentVO msgDenied = ask(store101, 101L, null, "会员1002有哪些可用的券？");
        assertThat(msgDenied.isSuccess()).isFalse();
        assertThat(msgDenied.getReply()).contains("该会员不在您的数据范围内");
        verify(marketingFeignClient, never()).memberCoupons(eq(1002L), anyLong(), any(), anyInt());

        // 他店订单 → 不返回金额/商品明细
        AiDtos.OrderAgentVO orderDenied = ask(store101, 101L, null, "帮我查订单 O2026122200000002 状态");
        assertThat(orderDenied.isSuccess()).isFalse();
        assertThat(toolsOf(orderDenied)).containsExactly("query_order");
        assertThat(orderDenied.getSteps().get(1).getOk()).isFalse();
        assertThat(orderDenied.getReply()).contains("该订单不在您的数据范围内")
                .doesNotContain("66.00").doesNotContain("机密商品");

        // 本店会员/本店订单正常
        AiDtos.OrderAgentVO infoOk = ask(store101, 101L, 1001L, "查一下会员的积分和余额");
        assertThat(infoOk.isSuccess()).isTrue();
        assertThat(infoOk.getReply()).contains("会员 #1001").contains("积分 120");
        AiDtos.OrderAgentVO couponOk = ask(store101, 101L, 1001L, "查一下这个会员的可用优惠券");
        assertThat(couponOk.isSuccess()).isTrue();
        assertThat(couponOk.getReply()).contains("满100减20券");
        AiDtos.OrderAgentVO orderOk = ask(store101, 101L, null, "帮我查订单 O2026122200000001 状态");
        assertThat(orderOk.isSuccess()).isTrue();
        assertThat(orderOk.getReply()).contains("状态 PAID").contains("应付 ¥32.00");

        // 门店请求他店 storeId 仍 40301
        BizException storeDenied = catchThrowableOfType(
                () -> ask(store101, 102L, null, "你好"), BizException.class);
        assertThat(storeDenied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // 品牌范围可见本品牌两店会员；他品牌范围（空集合）拒绝
        UserContext brand = ctx("BRAND", null);
        brand.setBrandId(1L);
        MarketingApiDtos.MemberCouponsResp brandCoupons = new MarketingApiDtos.MemberCouponsResp();
        brandCoupons.setMemberId(1002L);
        brandCoupons.setTotal(0);
        brandCoupons.setUsable(0);
        doReturn(brandCoupons).when(marketingFeignClient).memberCoupons(1002L, 1L, "USABLE", 10);
        AiDtos.OrderAgentVO brandOk = ask(brand, 101L, 1002L, "查一下这个会员的可用优惠券");
        assertThat(brandOk.isSuccess()).isTrue();
        assertThat(brandOk.getReply()).contains("会员 #1002");
        doReturn(new ArrayList<Long>())
                .when(memberFeignClient).memberIdsByScope(1L, 1L, null, 5000);
        AiDtos.OrderAgentVO brandDenied = ask(brand, 101L, 1002L, "查一下这个会员的可用优惠券");
        assertThat(brandDenied.isSuccess()).isFalse();
        assertThat(brandDenied.getReply()).contains("该会员不在您的数据范围内");

        // 跨租户仍隔离：租户 2 账号访问租户 1 门店 → 40401；会员内部接口也按租户返回 null
        UserContext tenant2 = ctx("ALL", null);
        tenant2.setTenantId(2L);
        BizException crossTenant = catchThrowableOfType(
                () -> ask(tenant2, 101L, 1002L, "查一下会员的积分和余额"), BizException.class);
        assertThat(crossTenant.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(crossTenant.getMessage()).contains("门店不存在");
        verify(memberFeignClient, never()).getMember(1002L, 2L);
    }

    @Test
    @DisplayName("客服 Agent 执行历史按执行人收敛（门店仅见自己 run、读他人详情 40301；链主全部；跨租户 40401；列表无 steps）")
    void runHistoryScopedByOperator() {
        UserContext storeUser1 = ctx("STORE", Collections.singletonList(101L));
        storeUser1.setUserId(9001L);
        UserContext storeUser2 = ctx("STORE", Collections.singletonList(101L));
        storeUser2.setUserId(9002L);

        AiDtos.OrderAgentVO run1 = ask(storeUser1, 101L, null, "你好");
        AiDtos.OrderAgentVO run2 = ask(storeUser2, 101L, null, "你好");
        assertThat(run1.getRunId()).isNotNull();
        assertThat(run2.getRunId()).isNotNull();
        assertThat(run1.getRunId()).isNotEqualTo(run2.getRunId());

        // 门店 9002：仅见自己的 run，列表不回 steps
        com.restaurant.saas.common.result.PageResult<AiDtos.OrderAgentHistoryVO> page2 =
                runLogService.page(storeUser2, 1, 10);
        assertThat(page2.getTotal()).isEqualTo(1);
        assertThat(page2.getList().get(0).getId()).isEqualTo(run2.getRunId());
        assertThat(page2.getList().get(0).getSteps()).isEmpty();
        // 本人详情可读含 steps
        AiDtos.OrderAgentHistoryVO own = runLogService.detail(storeUser2, run2.getRunId());
        assertThat(own.getId()).isEqualTo(run2.getRunId());
        assertThat(own.getSteps()).isNotEmpty();
        // 读他人（9001）run 详情 → 40301
        BizException denied = catchThrowableOfType(
                () -> runLogService.detail(storeUser2, run1.getRunId()), BizException.class);
        assertThat(denied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(denied.getMessage()).contains("无权查看");
        // 门店 9001 只见自己的 run
        assertThat(runLogService.page(storeUser1, 1, 10).getList())
                .extracting(AiDtos.OrderAgentHistoryVO::getId).containsExactly(run1.getRunId());

        // 链主 ALL 可见本租户全部 2 条
        assertThat(runLogService.page(all(), 1, 10).getTotal()).isEqualTo(2);
        assertThat(runLogService.detail(all(), run1.getRunId()).getId()).isEqualTo(run1.getRunId());
        assertThat(runLogService.detail(all(), run2.getRunId()).getId()).isEqualTo(run2.getRunId());

        // 跨租户仍 40401
        UserContext other = ctx("ALL", null);
        other.setTenantId(2L);
        assertThat(runLogService.page(other, 1, 10).getTotal()).isZero();
        BizException nf = catchThrowableOfType(() -> runLogService.detail(other, run1.getRunId()), BizException.class);
        assertThat(nf.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ===================== 大模型 Function Calling 循环 =====================

    @Test
    @DisplayName("LLM Agent：模型返回 tool_calls → 执行工具并回填 tool 消息 → 第二轮输出总结，轨迹记工具步")
    void llmAgentToolLoop() {
        doReturn(true).when(llmClient).isLlmAvailable();
        AiDtos.ChatTurn turn = new AiDtos.ChatTurn();
        turn.setRole("user");
        turn.setContent("之前问过地址");
        doReturn(new LlmClient.ChatResult(null, Collections.singletonList(
                new LlmClient.ToolCall("call_1", "recommend_combo", "{\"people\":2,\"budget\":100}"))))
                .doReturn(new LlmClient.ChatResult("为您推荐招牌牛肉面×2、本店限定酸梅汤×2、鲜肉小笼包×1，合计 94.00 元。", Collections.emptyList()))
                .when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        AiDtos.OrderAgentReq req = new AiDtos.OrderAgentReq();
        req.setStoreId(101L);
        req.setMessage("两个人吃，预算100以内推荐一下");
        req.setHistory(Collections.singletonList(turn));
        req.setMemberId(1001L);
        AiDtos.OrderAgentVO vo = agentService.run(all(), req);

        assertThat(vo.getSource()).isEqualTo("AGENT_LLM");
        assertThat(vo.getSourceLabel()).contains("大模型工具调用").contains("deepseek-chat");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(toolsOf(vo)).containsExactly("recommend_combo");
        assertThat(vo.getSteps().get(0).getResult()).contains("合计 ¥94.00");
        assertThat(vo.getRecommendations()).hasSize(3);
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("94.00");
        assertThat(vo.getReply()).contains("招牌牛肉面×2").contains("94.00");

        ArgumentCaptor<ArrayNode> msgCap = ArgumentCaptor.forClass(ArrayNode.class);
        verify(llmClient, times(2)).chatWithTools(anyString(), msgCap.capture(), any(ArrayNode.class));
        ArrayNode second = msgCap.getAllValues().get(1);
        // 第二轮消息：历史 user → 当前 user → assistant(tool_calls) → tool(结果)
        assertThat(second.size()).isEqualTo(4);
        assertThat(second.get(0).path("content").asText()).isEqualTo("之前问过地址");
        // 会话上下文把请求体 memberId 注入模型可见的用户消息，避免模型反问会员ID
        assertThat(second.get(1).path("content").asText()).contains("会员ID=1001").contains("两个人吃，预算100以内推荐一下");
        assertThat(second.get(2).path("role").asText()).isEqualTo("assistant");
        assertThat(second.get(2).path("tool_calls").get(0).path("id").asText()).isEqualTo("call_1");
        assertThat(second.get(3).path("role").asText()).isEqualTo("tool");
        assertThat(second.get(3).path("tool_call_id").asText()).isEqualTo("call_1");
        assertThat(second.get(3).path("content").asText()).contains("\"ok\":true").contains("招牌牛肉面");
    }

    @Test
    @DisplayName("LLM Agent 失败降级：未产生工具调用 → 整体降级规则规划；已调用工具后中断 → 不重跑、标记未完成")
    void llmFallbackAndPartialInterrupt() {
        doReturn(true).when(llmClient).isLlmAvailable();
        doThrow(new LlmException("AI 服务调用失败: timeout"))
                .when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));
        AiDtos.OrderAgentVO fb = ask("两个人吃，预算100以内推荐一下");
        assertThat(fb.getSource()).isEqualTo("AGENT_RULE_FALLBACK");
        assertThat(fb.getSourceLabel()).contains("已降级");
        assertThat(fb.isSuccess()).isTrue();
        assertThat(toolsOf(fb)).containsExactly("recommend_combo");
        assertThat(fb.getTotalAmount()).isEqualByComparingTo("94.00");
        assertThat(fb.getReply()).startsWith("（大模型调用失败，已降级为内置工具规划）").contains("招牌牛肉面");

        // 第一次成功调用只读工具，第二次模型中断 → 保留工具轨迹，不再执行规则规划
        doReturn(new LlmClient.ChatResult("先看一下门店信息", Collections.singletonList(
                new LlmClient.ToolCall("call_2", "get_store_info", "{}"))))
                .doThrow(new LlmException("AI 服务调用失败: reset"))
                .when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));
        AiDtos.OrderAgentVO partial = ask("门店地址在哪里？");
        assertThat(partial.getSource()).isEqualTo("AGENT_LLM");
        assertThat(partial.getSourceLabel()).contains("中断");
        assertThat(partial.isSuccess()).isFalse();
        assertThat(partial.getRuntimeRunId()).isNotBlank();
        assertThat(partial.getFallbackReason()).isEqualTo("LLM_FAILED");
        assertThat(toolsOf(partial)).containsExactly("get_store_info");
        // 思考步（模型 content）+ 工具步
        assertThat(partial.getSteps()).hasSize(2);
        assertThat(partial.getSteps().get(0).getThought()).contains("先看一下门店信息");
        assertThat(partial.getReply()).contains("AI 服务中断").contains("只读查询");
    }

    // ===================== 校验 / 历史 / MockMvc =====================

    @Test
    @DisplayName("参数与数据范围校验：空消息/缺门店/超长/memberId 非法 40001；越权 40301；门店不存在 40401")
    void validationAndAccess() {
        BizException e1 = catchThrowableOfType(() -> ask(all(), 101L, null, "   "), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).contains("请输入");

        BizException e2 = catchThrowableOfType(() -> ask(all(), null, null, "你好"), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e2.getMessage()).contains("storeId");

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 301; i++) sb.append('问');
        BizException e3 = catchThrowableOfType(() -> ask(all(), 101L, null, sb.toString()), BizException.class);
        assertThat(e3.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e3.getMessage()).contains("300");

        BizException e4 = catchThrowableOfType(() -> ask(all(), 101L, 0L, "你好"), BizException.class);
        assertThat(e4.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e4.getMessage()).contains("memberId");

        UserContext storeMgr = ctx("STORE", Arrays.asList(102L));
        BizException e5 = catchThrowableOfType(() -> ask(storeMgr, 101L, null, "你好"), BizException.class);
        assertThat(e5.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(e5.getMessage()).contains("超出数据范围");
        assertThat(ask(storeMgr, 102L, null, "你好").getStoreName()).isEqualTo("味多多·滨江店");

        BizException e6 = catchThrowableOfType(() -> ask(all(), 999L, null, "你好"), BizException.class);
        assertThat(e6.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e6.getMessage()).contains("门店不存在");
    }

    @Test
    @DisplayName("MockMvc：POST order-agent 返回轨迹与结果；GET runs/详情可查；无登录上下文 401/40101")
    void mockMvcEndpointsAndRunHistory() throws Exception {
        mockMvc.perform(post("/api/product/ai/order-agent")
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":101,\"message\":\"两个人吃，预算100以内推荐一下\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.source").value("AGENT_RULE"))
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.storeName").value("味多多·西湖店"))
                .andExpect(jsonPath("$.data.runId").isNumber())
                .andExpect(jsonPath("$.data.stepCount").value(2))
                .andExpect(jsonPath("$.data.steps[1].tool").value("recommend_combo"))
                .andExpect(jsonPath("$.data.steps[1].ok").value(true))
                .andExpect(jsonPath("$.data.recommendations[0].name").value("招牌牛肉面"))
                .andExpect(jsonPath("$.data.totalAmount").value(94.00));

        mockMvc.perform(get("/api/product/ai/order-agent/runs")
                        .param("pageNum", "1").param("pageSize", "5")
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].message").value("两个人吃，预算100以内推荐一下"))
                .andExpect(jsonPath("$.data.list[0].source").value("AGENT_RULE"))
                .andExpect(jsonPath("$.data.list[0].steps").isEmpty());

        Long runId = jdbc.queryForObject("SELECT id FROM ai_agent_run ORDER BY id DESC LIMIT 1", Long.class);
        mockMvc.perform(get("/api/product/ai/order-agent/runs/" + runId)
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(runId))
                .andExpect(jsonPath("$.data.steps[1].tool").value("recommend_combo"))
                .andExpect(jsonPath("$.data.steps[1].ok").value(true));

        mockMvc.perform(post("/api/product/ai/order-agent")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":101,\"message\":\"你好\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    @DisplayName("运行时治理接入：模型调用在隔离线程执行，执行记录落 runtimeRunId 与 tokensUsed")
    void runtimeGovernanceWired() {
        doReturn(true).when(llmClient).isLlmAvailable();
        java.util.List<String> threads = new java.util.concurrent.CopyOnWriteArrayList<>();
        doAnswer(inv -> {
            threads.add(Thread.currentThread().getName());
            return new LlmClient.ChatResult("门店营业时间为 09:00-22:00。", Collections.emptyList(), 156);
        }).when(llmClient).chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));

        AiDtos.OrderAgentVO vo = ask("门店几点营业？");
        assertThat(vo.getSource()).isEqualTo("AGENT_LLM");
        assertThat(vo.isSuccess()).isTrue();
        assertThat(threads).isNotEmpty().allMatch(t -> t.startsWith("saas-agent-"));
        assertThat(vo.getRuntimeRunId()).isNotBlank();
        assertThat(vo.getTokensUsed()).isEqualTo(156);
        assertThat(vo.getFallbackReason()).isNullOrEmpty();

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM ai_agent_run WHERE id = ?", vo.getRunId());
        assertThat(String.valueOf(row.get("RUNTIME_RUN_ID"))).isEqualTo(vo.getRuntimeRunId());
        assertThat(((Number) row.get("TOKENS_USED")).intValue()).isEqualTo(156);
        assertThat(String.valueOf(row.get("FALLBACK_REASON"))).isEmpty();
        AiDtos.OrderAgentHistoryVO detail = runLogService.detail(all(), vo.getRunId());
        assertThat(detail.getRuntimeRunId()).isEqualTo(vo.getRuntimeRunId());
        assertThat(detail.getTokensUsed()).isEqualTo(156);
    }
}
