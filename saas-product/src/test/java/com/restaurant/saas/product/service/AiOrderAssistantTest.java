package com.restaurant.saas.product.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.dto.AiDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI 智能客服（推荐点餐）集成测试（CI 临时 MySQL 实例 + Flyway + Mock OrgFeignClient；未配置 AI_API_KEY → 内置规则推荐）：
 * 预算/人数搭配（总价不超预算）、不辣/辣口味、面/饭筛选、纯饮品/小食、门店 FAQ、预算不足兜底、空菜单、
 * 参数与数据范围校验、MockMvc 接口与未登录拦截。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_product?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
@MockitoSettings(strictness = Strictness.LENIENT)
class AiOrderAssistantTest {

    @Autowired
    private AiOrderAssistantService assistantService;
    @Autowired
    private ProductCache productCache;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private OrgFeignClient orgFeignClient;

    @BeforeEach
    void resetFixtures() {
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
                + "(511,1,'CHAIN',0,2,'鲜榨橙汁','350ml','杯',15.00,0,1),"
                + "(507,1,'CHAIN',0,4,'鲜肉小笼包','6只','份',18.00,0,1),"
                + "(508,1,'CHAIN',0,4,'凉拌黄瓜','份','份',10.00,0,1)");
        jdbc.update("INSERT INTO prod_product_store (tenant_id, store_id, product_id, sale_price, price_override, status, stock) VALUES "
                + "(1,101,501,28.00,1,1,100),(1,101,504,22.00,0,1,100),(1,101,505,26.00,0,1,100),"
                + "(1,101,506,28.00,0,1,100),(1,101,512,30.00,0,1,100),(1,101,503,10.00,0,1,100),"
                + "(1,101,510,10.00,0,1,200),(1,101,511,15.00,0,1,200),(1,101,507,18.00,0,1,100),"
                + "(1,101,508,10.00,0,1,100),(1,102,501,32.00,0,1,80)");
        productCache.evictTenant(1L);
        productCache.evictTenant(2L);
        doReturn(store(101L, "味多多·西湖店", "杭州市西湖区文三路 1 号", "0571-88880001", "HZ-XH"))
                .when(orgFeignClient).getStore(101L);
        doReturn(store(102L, "味多多·滨江店", "杭州市滨江区江南大道 2 号", "", "HZ-BJ"))
                .when(orgFeignClient).getStore(102L);
        doReturn(store(103L, "味多多·新店", "杭州市上城区 3 号", "", "HZ-NEW"))
                .when(orgFeignClient).getStore(103L);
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

    private AiDtos.OrderAssistantVO ask(UserContext ctx, Long storeId, String message) {
        AiDtos.OrderAssistantReq req = new AiDtos.OrderAssistantReq();
        req.setStoreId(storeId);
        req.setMessage(message);
        return assistantService.assistant(ctx, req);
    }

    // ===================== 规则推荐 =====================

    @Test
    @DisplayName("两人预算100：招牌牛肉面×2 + 本店限定酸梅汤×2 + 鲜肉小笼包×1，合计 94.00 不超预算")
    void recommendWithinBudget() {
        AiDtos.OrderAssistantVO vo = ask(all(), 101L, "两个人吃，预算100以内推荐一下");
        assertThat(vo.getSource()).isEqualTo("RULE");
        assertThat(vo.getSourceLabel()).contains("未配置 AI_API_KEY");
        assertThat(vo.getStoreName()).isEqualTo("味多多·西湖店");
        assertThat(vo.getSuggestions()).isNotEmpty();
        assertThat(vo.getRecommendations()).hasSize(3);

        AiDtos.Recommendation main = vo.getRecommendations().get(0);
        assertThat(main.getProductId()).isEqualTo(501L);
        assertThat(main.getName()).isEqualTo("招牌牛肉面");
        assertThat(main.getQty()).isEqualTo(2);
        assertThat(main.getUnitPrice()).isEqualByComparingTo("28.00");
        assertThat(main.getSubtotal()).isEqualByComparingTo("56.00");
        assertThat(main.getJoinMemberDiscount()).isTrue();
        assertThat(main.getReason()).contains("招牌").contains("参与会员折扣");

        AiDtos.Recommendation drink = vo.getRecommendations().get(1);
        assertThat(drink.getProductId()).isEqualTo(503L);
        assertThat(drink.getCategoryName()).isEqualTo("饮品");
        assertThat(drink.getQty()).isEqualTo(2);
        assertThat(drink.getSubtotal()).isEqualByComparingTo("20.00");

        AiDtos.Recommendation side = vo.getRecommendations().get(2);
        assertThat(side.getProductId()).isEqualTo(507L);
        assertThat(side.getQty()).isEqualTo(1);
        assertThat(side.getSubtotal()).isEqualByComparingTo("18.00");

        assertThat(vo.getTotalAmount()).isEqualByComparingTo("94.00");
        assertThat(vo.getTotalAmount()).isLessThanOrEqualTo(new BigDecimal("100"));
        BigDecimal sum = BigDecimal.ZERO;
        for (AiDtos.Recommendation r : vo.getRecommendations()) {
            assertThat(r.getSubtotal()).isEqualByComparingTo(r.getUnitPrice().multiply(BigDecimal.valueOf(r.getQty())));
            sum = sum.add(r.getSubtotal());
        }
        assertThat(sum).isEqualByComparingTo(vo.getTotalAmount());
        assertThat(vo.getReply()).contains("2 位").contains("预算 100 元以内").contains("合计约 ¥94.00")
                .contains("招牌牛肉面").contains("参与会员折扣");
    }

    @Test
    @DisplayName("不辣偏好：排除含辣菜品、回复列出不辣可选并说明已避开含辣")
    void avoidSpicy() {
        AiDtos.OrderAssistantVO vo = ask(all(), 101L, "有哪些不辣的菜？");
        assertThat(vo.getRecommendations()).isNotEmpty();
        for (AiDtos.Recommendation r : vo.getRecommendations()) {
            assertThat(r.getName()).doesNotContain("辣");
        }
        assertThat(vo.getReply()).contains("不辣菜品有").contains("已为您避开含辣菜品");
        assertThat(vo.getReply()).doesNotContain("香辣牛肉拌面");
        assertThat(vo.getRecommendations().get(0).getName()).isEqualTo("招牌牛肉面");
    }

    @Test
    @DisplayName("辣味偏好：优先香辣牛肉拌面")
    void preferSpicy() {
        AiDtos.OrderAssistantVO vo = ask(all(), 101L, "来点辣的");
        assertThat(vo.getRecommendations()).isNotEmpty();
        AiDtos.Recommendation first = vo.getRecommendations().get(0);
        assertThat(first.getProductId()).isEqualTo(506L);
        assertThat(first.getName()).isEqualTo("香辣牛肉拌面");
        assertThat(first.getReason()).contains("香辣过瘾");
    }

    @Test
    @DisplayName("门店 FAQ：地址/电话/营业时间/问候")
    void storeFaq() {
        AiDtos.OrderAssistantVO addr = ask(all(), 101L, "门店地址在哪里？");
        assertThat(addr.getRecommendations()).isEmpty();
        assertThat(addr.getTotalAmount()).isEqualByComparingTo("0");
        assertThat(addr.getReply()).contains("味多多·西湖店").contains("杭州市西湖区文三路 1 号")
                .contains("0571-88880001").contains("HZ-XH");

        AiDtos.OrderAssistantVO phone = ask(all(), 101L, "联系电话是多少");
        assertThat(phone.getRecommendations()).isEmpty();
        assertThat(phone.getReply()).contains("0571-88880001");

        AiDtos.OrderAssistantVO hours = ask(all(), 101L, "你们几点打烊？");
        assertThat(hours.getRecommendations()).isEmpty();
        assertThat(hours.getReply()).contains("营业时间请以门店公示为准").contains("0571-88880001");

        AiDtos.OrderAssistantVO hello = ask(all(), 101L, "你好");
        assertThat(hello.getRecommendations()).isEmpty();
        assertThat(hello.getReply()).contains("AI 点餐助手").contains("10 款");
    }

    @Test
    @DisplayName("纯饮品 / 纯小食：四人来点喝的 → 4 杯；来点小吃 → 小食 1 份")
    void drinkAndSideOnly() {
        AiDtos.OrderAssistantVO drink = ask(all(), 101L, "四个人来点喝的");
        assertThat(drink.getRecommendations()).hasSize(1);
        AiDtos.Recommendation d = drink.getRecommendations().get(0);
        assertThat(d.getCategoryName()).isEqualTo("饮品");
        assertThat(d.getProductId()).isEqualTo(503L);
        assertThat(d.getQty()).isEqualTo(4);
        assertThat(d.getSubtotal()).isEqualByComparingTo("40.00");
        assertThat(d.getReason()).isEqualTo("解渴饮品");
        assertThat(drink.getTotalAmount()).isEqualByComparingTo("40.00");
        assertThat(drink.getReply()).contains("本店限定酸梅汤").contains("¥40.00");

        AiDtos.OrderAssistantVO side = ask(all(), 101L, "来点小吃");
        assertThat(side.getRecommendations()).hasSize(1);
        AiDtos.Recommendation s = side.getRecommendations().get(0);
        assertThat(s.getCategoryName()).isEqualTo("小食");
        assertThat(s.getProductId()).isEqualTo(508L);
        assertThat(s.getName()).isEqualTo("凉拌黄瓜");
        assertThat(s.getQty()).isEqualTo(1);
        assertThat(s.getReason()).isEqualTo("休闲小食");
        assertThat(side.getTotalAmount()).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("预算不足：明确提示最便宜主食与建议预算，不返回推荐")
    void budgetTooLow() {
        AiDtos.OrderAssistantVO vo = ask(all(), 101L, "一个人吃，预算15元");
        assertThat(vo.getRecommendations()).isEmpty();
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("0");
        assertThat(vo.getReply()).contains("预算略显紧张").contains("番茄鸡蛋面").contains("22.00").contains("15");
    }

    @Test
    @DisplayName("品类筛选：想吃饭 → 米饭类主食；预算 40 恰好用完")
    void ricePreference() {
        AiDtos.OrderAssistantVO vo = ask(all(), 101L, "想吃饭，预算40");
        assertThat(vo.getRecommendations()).isNotEmpty();
        AiDtos.Recommendation first = vo.getRecommendations().get(0);
        assertThat(first.getName()).contains("饭");
        assertThat(first.getProductId()).isEqualTo(512L);
        assertThat(first.getSubtotal()).isEqualByComparingTo("30.00");
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("40.00");
        assertThat(vo.getTotalAmount()).isLessThanOrEqualTo(new BigDecimal("40"));
    }

    // ===================== 校验 / 范围 / 空菜单 =====================

    @Test
    @DisplayName("参数与数据范围：空消息 40001、缺 storeId 40001、超长 40001、门店越权 40301、门店不存在 40401")
    void validationAndAccess() {
        BizException e1 = catchThrowableOfType(() -> ask(all(), 101L, "   "), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).contains("请输入");

        AiDtos.OrderAssistantReq noStore = new AiDtos.OrderAssistantReq();
        noStore.setMessage("你好");
        BizException e2 = catchThrowableOfType(() -> assistantService.assistant(all(), noStore), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e2.getMessage()).contains("storeId");

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 301; i++) sb.append('问');
        BizException e3 = catchThrowableOfType(() -> ask(all(), 101L, sb.toString()), BizException.class);
        assertThat(e3.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e3.getMessage()).contains("300");

        UserContext storeMgr = ctx("STORE", Arrays.asList(102L));
        BizException e4 = catchThrowableOfType(() -> ask(storeMgr, 101L, "你好"), BizException.class);
        assertThat(e4.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(e4.getMessage()).contains("超出数据范围");
        // 店长可问本店
        assertThat(ask(storeMgr, 102L, "你好").getStoreName()).isEqualTo("味多多·滨江店");

        BizException e5 = catchThrowableOfType(() -> ask(all(), 999L, "你好"), BizException.class);
        assertThat(e5.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e5.getMessage()).contains("门店不存在");
    }

    @Test
    @DisplayName("空菜单门店：提示暂无在售商品，不返回推荐")
    void emptyMenuStore() {
        AiDtos.OrderAssistantVO vo = ask(all(), 103L, "两个人吃，预算100推荐一下");
        assertThat(vo.getStoreName()).isEqualTo("味多多·新店");
        assertThat(vo.getRecommendations()).isEmpty();
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("0");
        assertThat(vo.getReply()).contains("暂无在售商品");
    }

    @Test
    @DisplayName("MockMvc：POST /api/product/ai/order-assistant 正常返回；无上下文 401/40101")
    void mockMvcEndpoint() throws Exception {
        String body = "{\"storeId\":101,\"message\":\"两个人吃，预算100以内推荐一下\"}";
        mockMvc.perform(post("/api/product/ai/order-assistant")
                        .header("X-User-Id", "9001").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL").header("X-Permissions", "*")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.storeName").value("味多多·西湖店"))
                .andExpect(jsonPath("$.data.source").value("RULE"))
                .andExpect(jsonPath("$.data.recommendations[0].name").value("招牌牛肉面"))
                .andExpect(jsonPath("$.data.recommendations[0].qty").value(2))
                .andExpect(jsonPath("$.data.totalAmount").value("94.00"));

        mockMvc.perform(post("/api/product/ai/order-assistant")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }
}
