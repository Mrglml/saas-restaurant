package com.restaurant.saas.marketing.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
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
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 营销数据范围测试：列表/详情按数据范围收敛且保持一致：
 * CI 临时 MySQL 实例 + Flyway 种子（活动 #1/#2 TENANT、#3 STORE 101、#4~#12 TENANT；券实例 #3001 属会员 1001 门店 101）。
 * Org / Member Feign 被 Mock（品牌 1 门店 [101,102]；门店 101→会员[1001]、102→[1002]）。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class MarketingDataScopeApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;

    private static OrgStoreDTO store(Long id, Long brandId) {
        OrgStoreDTO s = new OrgStoreDTO();
        s.setId(id);
        s.setTenantId(1L);
        s.setBrandId(brandId);
        s.setName("门店" + id);
        return s;
    }

    @BeforeEach
    void setUp() {
        when(orgFeignClient.getStore(101L)).thenReturn(store(101L, 1L));
        when(orgFeignClient.getStore(102L)).thenReturn(store(102L, 1L));
        when(orgFeignClient.listStores(any(), any())).thenAnswer(inv -> {
            Object brandId = inv.getArgument(1);
            if (brandId instanceof Number && ((Number) brandId).longValue() == 1L) {
                return Arrays.asList(store(101L, 1L), store(102L, 1L));
            }
            return Collections.emptyList();
        });
        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), anyInt())).thenAnswer(inv -> {
            Object brandId = inv.getArgument(1);
            Object storeIds = inv.getArgument(2);
            if (brandId instanceof Number && ((Number) brandId).longValue() == 1L) {
                return Arrays.asList(1001L, 1002L);
            }
            if (storeIds instanceof List) {
                List<?> ids = (List<?>) storeIds;
                if (ids.contains(101L)) return Arrays.asList(1001L);
                if (ids.contains(102L)) return Arrays.asList(1002L);
            }
            return Collections.emptyList();
        });
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String scope,
                                             Long brandId, String storeIds) {
        req.header("X-User-Id", "1").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Data-Scope", scope).header("X-Permissions", "*");
        if (brandId != null) req.header("X-Brand-Id", String.valueOf(brandId));
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    private List<Long> idsOf(String url, MockHttpServletRequestBuilder req) throws Exception {
        String body = mockMvc.perform(as(req, "STORE", null, "101"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Long> ids = new ArrayList<>();
        for (JsonNode n : MAPPER.readTree(body).path("data").path("list")) ids.add(n.path("id").asLong());
        return ids;
    }

    @Test
    @DisplayName("活动列表按数据范围收敛（store102 不见 STORE 101 #3；门店不见 TENANT 活动）")
    void activityListScopedByDataScope() throws Exception {
        mockMvc.perform(as(get("/api/marketing/activities").param("pageSize", "100"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[*].id", contains(3)))
                .andExpect(jsonPath("$.data.list[0].scopeType").value("STORE"))
                .andExpect(jsonPath("$.data.list[0].scopeId").value(101));
        mockMvc.perform(as(get("/api/marketing/activities").param("pageSize", "100"), "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.list", hasSize(0)));
        // 品牌 1：仅本品牌 + 本品牌门店（101/102）范围，不含 TENANT 活动
        mockMvc.perform(as(get("/api/marketing/activities").param("pageSize", "100"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[*].id", contains(3)));
        // 连锁 ALL：仍可见全部 12 条
        mockMvc.perform(as(get("/api/marketing/activities").param("pageSize", "100"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(12));
    }

    @Test
    @DisplayName("列表与详情一致（列表内每个活动详情均 200；不可见活动详情 40301）")
    void listAndDetailConsistent() throws Exception {
        String[][] contexts = {{"STORE", "", "101"}, {"STORE", "", "102"}, {"BRAND", "1", ""}, {"ALL", "", ""}};
        for (String[] c : contexts) {
            String scope = c[0], stores = c[2];
            Long brand = c[1].isEmpty() ? null : Long.valueOf(c[1]);
            MockHttpServletRequestBuilder listReq = as(get("/api/marketing/activities").param("pageSize", "100"), scope, brand,
                    stores.isEmpty() ? null : stores);
            String body = mockMvc.perform(listReq).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode list = MAPPER.readTree(body).path("data").path("list");
            for (JsonNode n : list) {
                long id = n.path("id").asLong();
                mockMvc.perform(as(get("/api/marketing/activities/" + id), scope, brand, stores.isEmpty() ? null : stores))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.id").value(id));
            }
        }
        // 门店 101：STORE 101 #3 可见，但 TENANT #1 详情 40301（且不在列表内）
        mockMvc.perform(as(get("/api/marketing/activities/3"), "STORE", null, "101"))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/marketing/activities/1"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/marketing/activities/3"), "STORE", null, "102"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    @DisplayName("券模板列表按范围收敛（store102 不含 STORE 101 模板 #3；门店不含 TENANT 模板）")
    void couponTemplatesScoped() throws Exception {
        mockMvc.perform(as(get("/api/marketing/coupon-templates").param("pageSize", "50"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[*].id", contains(3)));
        mockMvc.perform(as(get("/api/marketing/coupon-templates").param("pageSize", "50"), "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/marketing/coupon-templates").param("pageSize", "50"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[*].id", contains(3)));
        mockMvc.perform(as(get("/api/marketing/coupon-templates").param("pageSize", "50"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.list[*].id", contains(3, 2, 1)));
    }

    @Test
    @DisplayName("券实例/精准营销按范围收敛；门店不可见/执行 TENANT 级活动（40301）")
    void couponInstancesCampaignAndExecuteScoped() throws Exception {
        // 券实例 #3001 属会员 1001（门店 101）
        mockMvc.perform(as(get("/api/marketing/coupon-instances").param("pageSize", "50"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(3001));
        mockMvc.perform(as(get("/api/marketing/coupon-instances").param("pageSize", "50"), "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/marketing/coupon-instances").param("pageSize", "50").param("memberId", "1002"),
                "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/marketing/coupon-instances").param("pageSize", "50"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(as(get("/api/marketing/coupon-instances").param("pageSize", "50"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        // 精准营销列表 #8 为 TENANT 活动：门店/品牌不可见，ALL 可见
        mockMvc.perform(as(get("/api/marketing/campaigns"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/marketing/campaigns"), "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/marketing/campaigns"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/marketing/campaigns"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(8));

        // 门店对 TENANT 活动/精准营销：详情、成员、执行均 40301，且不落执行明细
        for (MockHttpServletRequestBuilder req : Arrays.asList(
                get("/api/marketing/activities/8"),
                get("/api/marketing/campaigns/8"),
                get("/api/marketing/campaigns/8/members"))) {
            mockMvc.perform(as(req, "STORE", null, "101"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40301));
        }
        mockMvc.perform(as(post("/api/marketing/campaigns/8/execute"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        Integer joins = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity_join WHERE activity_id = 8", Integer.class);
        assertThat(joins).isZero();

        // 门店发券：不可用非本店范围模板/越权会员；越权请求 40301
        mockMvc.perform(as(post("/api/marketing/coupons/grant").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":1,\"memberIds\":[1001]}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(post("/api/marketing/coupons/grant").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":3,\"memberIds\":[1002]}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        // 确认没有任何越权发券流水/新实例
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("报表接口按数据范围收敛（券积分报表按范围会员；活动报表仅可见活动；越权 activityId 40301）")
    void reportsScopedByDataScope() throws Exception {
        // 券与积分报表：种子仅 1 张券实例（会员 1001 = 门店 101）
        mockMvc.perform(as(get("/api/marketing/stats/coupon-points"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.coupon.total").value(1))
                .andExpect(jsonPath("$.data.coupon.unused").value(1));
        mockMvc.perform(as(get("/api/marketing/stats/coupon-points"), "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.coupon.total").value(0))
                .andExpect(jsonPath("$.data.coupon.unused").value(0))
                .andExpect(jsonPath("$.data.couponTrend", hasSize(7)))
                .andExpect(jsonPath("$.data.points.rewardSuccessCount").value(0));
        mockMvc.perform(as(get("/api/marketing/stats/coupon-points"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.coupon.total").value(1));
        mockMvc.perform(as(get("/api/marketing/stats/coupon-points"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.coupon.total").value(1));

        // 活动效果报表：门店 101 仅可见 STORE 101 活动 #3；门店 102 无可见活动
        mockMvc.perform(as(get("/api/marketing/stats/activity"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].activityId").value(3));
        mockMvc.perform(as(get("/api/marketing/stats/activity"), "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(as(get("/api/marketing/stats/activity"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].activityId").value(3));
        mockMvc.perform(as(get("/api/marketing/stats/activity"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(12)));

        // 越权 activityId：门店 101 读 TENANT 活动 #1 / 他店活动 #3 → 40301；本店活动 #3 正常
        mockMvc.perform(as(get("/api/marketing/stats/activity").param("activityId", "1"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/marketing/stats/activity").param("activityId", "3"), "STORE", null, "102"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/marketing/stats/activity").param("activityId", "3"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].activityId").value(3));
        // ALL 指定活动 #1：正常统计（种子券实例 1 张）
        mockMvc.perform(as(get("/api/marketing/stats/activity").param("activityId", "1"), "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].activityId").value(1))
                .andExpect(jsonPath("$.data[0].couponGranted").value(1));
    }
}
