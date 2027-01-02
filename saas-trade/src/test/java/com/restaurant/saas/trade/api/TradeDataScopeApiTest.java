package com.restaurant.saas.trade.api;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 交易域写路径数据范围测试：门店账号对非本店门店的试算/加购/下单/秒杀/拼团全部 40301，本店正常；品牌越权 40301。
 * CI 临时 MySQL 实例 + Flyway + MockMvc；远端 Feign（org/product/marketing/member/pay）Mock。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class TradeDataScopeApiTest {

    private static final Long TENANT = 1L;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private ProductFeignClient productFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private PayFeignClient payFeignClient;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM trade_cart_item");
        jdbc.update("DELETE FROM trade_order_promo");
        jdbc.update("DELETE FROM trade_order_item");
        jdbc.update("DELETE FROM trade_order");
        jdbc.update("DELETE FROM trade_group_buy_member");
        jdbc.update("DELETE FROM trade_group_buy_group");

        when(orgFeignClient.getStore(anyLong())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            OrgStoreDTO s = new OrgStoreDTO();
            s.setId(id);
            s.setTenantId(TENANT);
            s.setBrandId(id != null && id == 201L ? 2L : 1L);
            s.setName("门店" + id);
            return s;
        });
        // 当前可访问会员：仅 1001（模拟门店 101 / 品牌 1 范围内会员）
        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), anyInt()))
                .thenReturn(new ArrayList<>(Collections.singletonList(1001L)));
        when(productFeignClient.priceBatch(any())).thenAnswer(inv -> {
            ProductApiDtos.PriceBatchReq req = inv.getArgument(0);
            List<ProductApiDtos.PriceItem> out = new ArrayList<>();
            for (ProductApiDtos.Item it : req.getItems()) {
                ProductApiDtos.PriceItem p = new ProductApiDtos.PriceItem();
                p.setProductId(it.getProductId());
                p.setSkuId(it.getSkuId() == null ? 0L : it.getSkuId());
                p.setQty(it.getQty());
                p.setProductName("招牌牛肉面");
                p.setSpec("大份");
                p.setUnit("份");
                p.setEffectivePrice(new BigDecimal("28.00"));
                p.setSaleable(true);
                out.add(p);
            }
            return out;
        });
        when(marketingFeignClient.activitySnapshot(anyLong(), anyLong())).thenAnswer(inv -> {
            Long aid = inv.getArgument(0);
            return aid != null && aid == 104L ? groupBuySnap("TENANT", null) : seckillSnap("TENANT", null);
        });
        ProductApiDtos.StockOpResult stockOk = new ProductApiDtos.StockOpResult();
        stockOk.setSuccess(true);
        when(productFeignClient.reserve(any())).thenReturn(stockOk);
        when(payFeignClient.createPayment(any())).thenReturn(new com.restaurant.saas.api.pay.PayApiDtos.PaymentVO());
        when(payFeignClient.closePayment(any(), any())).thenReturn(new com.restaurant.saas.api.pay.PayApiDtos.PaymentVO());
    }

    private static MarketingApiDtos.ActivitySnapshot seckillSnap(String scopeType, Long scopeId) {
        MarketingApiDtos.ActivitySnapshot s = new MarketingApiDtos.ActivitySnapshot();
        s.setId(103L);
        s.setTenantId(TENANT);
        s.setName("限时秒杀");
        s.setActivityType("SECKILL");
        s.setScopeType(scopeType);
        s.setScopeId(scopeId);
        s.setStatus("ENABLED");
        s.setStartTime(java.time.LocalDateTime.now().minusDays(1));
        s.setEndTime(java.time.LocalDateTime.now().plusDays(1));
        return s;
    }

    private static MarketingApiDtos.ActivitySnapshot groupBuySnap(String scopeType, Long scopeId) {
        MarketingApiDtos.ActivitySnapshot s = new MarketingApiDtos.ActivitySnapshot();
        s.setId(104L);
        s.setTenantId(TENANT);
        s.setName("双人拼团享6折");
        s.setActivityType("GROUP_BUY");
        s.setScopeType(scopeType);
        s.setScopeId(scopeId);
        s.setRuleJson("{\"teamSize\":2,\"validMinutes\":30,\"perLimit\":0}");
        s.setStatus("ENABLED");
        s.setStartTime(java.time.LocalDateTime.now().minusDays(1));
        s.setEndTime(java.time.LocalDateTime.now().plusDays(1));
        MarketingApiDtos.ItemSnap it = new MarketingApiDtos.ItemSnap();
        it.setItemType("PRODUCT");
        it.setItemId(501L);
        it.setActivityPrice(new BigDecimal("60.00"));
        s.setItems(new ArrayList<>(Collections.singletonList(it)));
        return s;
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String scope, Long brandId, String storeIds) {
        req.header("X-User-Id", "3").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Role-Codes", "STORE_MANAGER")
                .header("X-Data-Scope", scope).header("X-Permissions", "*");
        if (brandId != null) req.header("X-Brand-Id", String.valueOf(brandId));
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    @Test
    @DisplayName("门店账号对 102 店 5 个写入口全部 40301：calculate / cart add / orders / seckill-orders / group-buy")
    void storeActorCannotWriteOtherStore() throws Exception {
        mockMvc.perform(as(post("/api/trade/calculate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":102,\"memberId\":1001,\"items\":[{\"productId\":501,\"qty\":1}]}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(post("/api/trade/cart/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":102,\"productId\":501,\"qty\":1,\"memberId\":1001}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(get("/api/trade/cart").param("storeId", "102").param("memberId", "1001"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(post("/api/trade/orders").header("Idempotency-Key", "scope-other-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":102,\"memberId\":1001,\"items\":[{\"productId\":501,\"qty\":1}]}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(post("/api/trade/seckill-orders").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":103,\"skuId\":101,\"qty\":1,\"storeId\":102,\"memberId\":1001}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(post("/api/trade/group-buy/groups").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":104,\"productId\":501,\"qty\":1,\"storeId\":102,\"memberId\":1001}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        // 越权写路径不产生任何购物车/订单/拼团数据
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_cart_item", Integer.class)).isZero();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order", Integer.class)).isZero();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_group_buy_group", Integer.class)).isZero();
    }

    @Test
    @DisplayName("门店账号本店 101 正常：购物车加购/查询/清空成功；指定范围外会员 40301")
    void storeActorOwnStoreAllowed() throws Exception {
        mockMvc.perform(as(post("/api/trade/cart/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":101,\"productId\":501,\"qty\":2,\"memberId\":1001}"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalQty").value(2));

        mockMvc.perform(as(get("/api/trade/cart").param("storeId", "101").param("memberId", "1001"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].productId").value(501));

        // 显式携带范围外会员 → 40301（即便门店在本店范围）
        mockMvc.perform(as(post("/api/trade/cart/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":101,\"productId\":501,\"qty\":1,\"memberId\":2001}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(get("/api/trade/cart").param("storeId", "101").param("memberId", "2001"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/trade/cart").param("storeId", "101").param("memberId", "1001"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalQty").value(0));
    }

    @Test
    @DisplayName("品牌账号：本品牌门店 101 正常，跨品牌门店 201 40301")
    void brandActorScoped() throws Exception {
        mockMvc.perform(as(get("/api/trade/cart").param("storeId", "201").param("memberId", "1001"), "BRAND", 1L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(get("/api/trade/cart").param("storeId", "101").param("memberId", "1001"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("活动适用门店与下单门店一致性：STORE/101 秒杀/拼团活动不能在 102 店下单（即使连锁账号）")
    void activityScopeMustCoverStore() throws Exception {
        when(marketingFeignClient.activitySnapshot(eq(103L), eq(TENANT))).thenReturn(seckillSnap("STORE", 101L));
        when(marketingFeignClient.activitySnapshot(eq(104L), eq(TENANT))).thenReturn(groupBuySnap("STORE", 101L));

        mockMvc.perform(as(post("/api/trade/seckill-orders").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":103,\"skuId\":101,\"qty\":1,\"storeId\":102,\"memberId\":1001}"), "ALL", null, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(post("/api/trade/group-buy/groups").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":104,\"productId\":501,\"qty\":1,\"storeId\":102,\"memberId\":1001}"), "ALL", null, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        // 本店 101 与活动适用门店一致 → 进入业务（拼团成功创建）
        mockMvc.perform(as(post("/api/trade/group-buy/groups").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":104,\"productId\":501,\"qty\":1,\"storeId\":101,\"memberId\":1001}"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.orderNo").isString());
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
                "SELECT store_id FROM trade_order WHERE order_type = 'GROUP_BUY' ORDER BY id DESC LIMIT 1", Long.class))
                .isEqualTo(101L);
    }
}
