package com.restaurant.saas.marketing.api;

import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.api.trade.TradeFeignClient;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 积分商城数据范围测试（CI 临时 MySQL 实例 + Flyway 种子活动 #10 TENANT 积分商城）：
 * 门店/品牌不可维护租户级商城兑换品明细；门店只能为范围内会员兑换；品牌限本品牌会员；连锁管理员正常。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class PointsMallScopeApiTest {

    private static final long TENANT = 1L;
    private static final long MALL_ACTIVITY = 10L;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private TradeFeignClient tradeFeignClient;

    private Long giftItemId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mkt_points_exchange");
        jdbc.update("DELETE FROM mkt_activity_item WHERE activity_id = ? AND item_type = 'POINTS_ITEM' AND item_id = 8888", MALL_ACTIVITY);
        jdbc.update("INSERT INTO mkt_activity_item (tenant_id, activity_id, item_type, item_id, ref_type, qty, points_price, cash_price, stock_total, stock_left, per_limit, sort) "
                + "VALUES (1, 10, 'POINTS_ITEM', 8888, 'GIFT', 1, 10, 0.00, 5, 5, 5, 1)");
        giftItemId = jdbc.queryForObject("SELECT id FROM mkt_activity_item WHERE activity_id = ? AND item_id = 8888", Long.class, MALL_ACTIVITY);

        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), anyInt())).thenAnswer(inv -> {
            Object brandId = inv.getArgument(1);
            if (brandId instanceof Number) return new ArrayList<>(Arrays.asList(1001L, 1002L));
            return new ArrayList<>(Collections.singletonList(1001L));
        });
        when(memberFeignClient.getMember(anyLong(), anyLong())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            if (id != null && id == 999999L) return null;
            MemberApiDtos.MemberBrief b = new MemberApiDtos.MemberBrief();
            b.setId(id);
            b.setStatus(1);
            return b;
        });
        when(memberFeignClient.pointsChange(any())).thenReturn(new MemberApiDtos.PointsResult());
        TradeApiDtos.RedeemCodeVO rv = new TradeApiDtos.RedeemCodeVO();
        rv.setId(900L);
        rv.setCode("RC-TEST-001");
        when(tradeFeignClient.createRedeemCode(any())).thenReturn(rv);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String scope, Long brandId, String storeIds) {
        req.header("X-User-Id", "3").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Role-Codes", "STORE_MANAGER")
                .header("X-Data-Scope", scope).header("X-Permissions", "*");
        if (brandId != null) req.header("X-Brand-Id", String.valueOf(brandId));
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    private int stockLeft() {
        Integer n = jdbc.queryForObject("SELECT stock_left FROM mkt_activity_item WHERE id = ?", Integer.class, giftItemId);
        return n == null ? 0 : n;
    }

    @Test
    @DisplayName("门店为 102 店会员兑换 40301 且不扣分/不落码/库存不变；本店会员 1001 兑换成功")
    void storeExchangeScopedToOwnMembers() throws Exception {
        // 跨店会员 1002 → 40301
        mockMvc.perform(as(post("/api/marketing/points-mall/exchanges").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + giftItemId + ",\"qty\":1,\"memberId\":1002}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        verify(memberFeignClient, never()).pointsChange(any());
        verify(tradeFeignClient, never()).createRedeemCode(any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_points_exchange", Integer.class)).isZero();
        assertThat(stockLeft()).isEqualTo(5);

        // 本店会员 1001 → 成功
        mockMvc.perform(as(post("/api/marketing/points-mall/exchanges").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + giftItemId + ",\"qty\":1,\"memberId\":1001}"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.pointsCost").value(10))
                .andExpect(jsonPath("$.data.redeemCode").value("RC-TEST-001"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_points_exchange WHERE member_id = 1001", Integer.class)).isEqualTo(1);
        assertThat(stockLeft()).isEqualTo(4);

        // 连锁管理员可为任意会员（含 1002）兑换
        mockMvc.perform(as(post("/api/marketing/points-mall/exchanges").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + giftItemId + ",\"qty\":1,\"memberId\":1002}"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertThat(stockLeft()).isEqualTo(3);
    }

    @Test
    @DisplayName("品牌管理员可为本品牌会员 1002 兑换；范围外品牌会员 40301")
    void brandExchangeScopedToBrandMembers() throws Exception {
        mockMvc.perform(as(post("/api/marketing/points-mall/exchanges").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + giftItemId + ",\"qty\":1,\"memberId\":1002}"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), anyInt()))
                .thenReturn(new ArrayList<>(Collections.singletonList(1001L)));
        mockMvc.perform(as(post("/api/marketing/points-mall/exchanges").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + giftItemId + ",\"qty\":1,\"memberId\":1002}"), "BRAND", 1L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    @DisplayName("不存在的会员（ALL 账号）40401 且不扣分/不发码")
    void exchangeMissingMemberRejected() throws Exception {
        mockMvc.perform(as(post("/api/marketing/points-mall/exchanges").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemId\":" + giftItemId + ",\"qty\":1,\"memberId\":999999}"), "ALL", null, null))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
        verify(memberFeignClient, never()).pointsChange(any());
        assertThat(stockLeft()).isEqualTo(5);
    }

    @Test
    @DisplayName("门店/品牌不可新增/修改租户级积分商城兑换品，也不可读租户级明细；连锁管理员正常")
    void tenantMallItemsProtected() throws Exception {
        String body = "{\"itemId\":9999,\"refType\":\"GIFT\",\"qty\":1,\"pointsPrice\":5,\"stockTotal\":2,\"perLimit\":1,\"sort\":1}";
        // 门店/品牌新增租户级兑换品 → 40301 不落库
        mockMvc.perform(as(post("/api/marketing/points-mall/items?activityId=" + MALL_ACTIVITY)
                        .contentType(MediaType.APPLICATION_JSON).content(body), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(post("/api/marketing/points-mall/items?activityId=" + MALL_ACTIVITY)
                        .contentType(MediaType.APPLICATION_JSON).content(body), "BRAND", 1L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        // 未传 activityId（缺省 firstMall）：无可访问商城 → 40301（租户商城存在但不在范围内）
        mockMvc.perform(as(post("/api/marketing/points-mall/items")
                        .contentType(MediaType.APPLICATION_JSON).content(body), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity_item WHERE item_id = 9999", Integer.class)).isZero();

        // 门店/品牌修改现有兑换品价格 → 40301 原值不变
        Long seedItemId = jdbc.queryForObject("SELECT id FROM mkt_activity_item WHERE activity_id = ? AND item_type = 'POINTS_ITEM' ORDER BY id LIMIT 1", Long.class, MALL_ACTIVITY);
        mockMvc.perform(as(put("/api/marketing/points-mall/items/" + seedItemId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"pointsPrice\":2}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT points_price FROM mkt_activity_item WHERE id = ?", Integer.class, seedItemId))
                .isEqualTo(500);

        // 门店读取租户级明细 40301；缺省列表仅返回可访问商城（空）
        mockMvc.perform(as(get("/api/marketing/points-mall/items?activityId=" + MALL_ACTIVITY), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/marketing/points-mall/items"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));

        // 连锁管理员正常新增
        mockMvc.perform(as(post("/api/marketing/points-mall/items?activityId=" + MALL_ACTIVITY)
                        .contentType(MediaType.APPLICATION_JSON).content(body), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.itemId").value(9999));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity_item WHERE activity_id = ? AND item_id = 9999", Integer.class, MALL_ACTIVITY))
                .isEqualTo(1);
    }
}
