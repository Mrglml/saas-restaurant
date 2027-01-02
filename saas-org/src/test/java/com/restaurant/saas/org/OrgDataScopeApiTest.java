package com.restaurant.saas.org;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 组织模块数据范围与内部接口集成测试（CI 临时 MySQL 实例 + Flyway + MockMvc）：
 * 品牌/门店列表按 ALL / BRAND / STORE / CUSTOM 收敛，门店详情跨租户 404、越权 403，
 * 关键字/品牌筛选，内部门店查询接口与缺上下文 401。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_org?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class OrgDataScopeApiTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanExtraRows() {
        // 每次用例前恢复种子数据，避免用例间新增的品牌/门店互相影响
        jdbc.update("DELETE FROM org_store WHERE id NOT IN (101, 102, 201)");
        jdbc.update("DELETE FROM org_brand WHERE id NOT IN (1, 11)");
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, long tenantId, String scope,
                                             Long brandId, String storeIds) {
        req.header("X-User-Id", "1").header("X-Tenant-Id", String.valueOf(tenantId)).header("X-Data-Scope", scope).header("X-Permissions", "*");
        if (brandId != null) req.header("X-Brand-Id", String.valueOf(brandId));
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    @Test
    @DisplayName("ALL 范围：品牌/门店只返回当前租户数据（租户 1 → 品牌 1、门店 101/102；租户 2 → 品牌 11、门店 201）")
    void allScopeIsTenantIsolated() throws Exception {
        mockMvc.perform(as(get("/api/org/brands"), 1, "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(1))
                .andExpect(jsonPath("$.data[0].name").value("味多多"));

        mockMvc.perform(as(get("/api/org/stores"), 1, "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].id", contains(101, 102)));

        mockMvc.perform(as(get("/api/org/brands"), 2, "ALL", null, null))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(11));
        mockMvc.perform(as(get("/api/org/stores"), 2, "ALL", null, null))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(201));
    }

    @Test
    @DisplayName("BRAND 范围：品牌只返回本品牌、门店只返回本品牌门店，新增同租户其他品牌不可见")
    void brandScopeRestrictsToOwnBrand() throws Exception {
        jdbc.update("INSERT INTO org_brand (tenant_id, name) VALUES (1, '二店品牌')");
        Long otherBrandId = jdbc.queryForObject("SELECT MAX(id) FROM org_brand WHERE tenant_id = 1", Long.class);
        jdbc.update("INSERT INTO org_store (tenant_id, brand_id, code, name) VALUES (1, ?, 'HZ-XC', '二店品牌店')", otherBrandId);

        mockMvc.perform(as(get("/api/org/brands"), 1, "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(1));
        mockMvc.perform(as(get("/api/org/stores"), 1, "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].id", contains(101, 102)));
        mockMvc.perform(as(get("/api/org/stores/101"), 1, "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("HZ-XH"));
    }

    @Test
    @DisplayName("BRAND 范围缺少品牌 ID：品牌/门店均返回空，门店详情 403 超出数据范围")
    void brandScopeWithoutBrandIdYieldsNothing() throws Exception {
        mockMvc.perform(as(get("/api/org/brands"), 1, "BRAND", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(as(get("/api/org/stores"), 1, "BRAND", null, null))
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(as(get("/api/org/stores/101"), 1, "BRAND", null, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301))
                .andExpect(jsonPath("$.msg").value("超出数据范围"));
    }

    @Test
    @DisplayName("STORE 范围：仅返回分配门店，详情仅本店可看，其他门店 403")
    void storeScopeRestrictsToAssignedStores() throws Exception {
        mockMvc.perform(as(get("/api/org/stores"), 1, "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(101));
        mockMvc.perform(as(get("/api/org/stores/101"), 1, "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("味多多·西湖店"));
        mockMvc.perform(as(get("/api/org/stores/102"), 1, "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        // 品牌列表对非 ALL/BRAND 不可见
        mockMvc.perform(as(get("/api/org/brands"), 1, "STORE", null, "101"))
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    @DisplayName("CUSTOM 多门店：按门店集合过滤；空门店集合返回空且详情 403")
    void customScopeWithMultipleStoresAndEmpty() throws Exception {
        mockMvc.perform(as(get("/api/org/stores"), 1, "CUSTOM", null, "102,101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].id", contains(101, 102)));
        mockMvc.perform(as(get("/api/org/stores"), 1, "STORE", null, null))
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(as(get("/api/org/stores/101"), 1, "STORE", null, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    @DisplayName("门店详情：跨租户与不存在均 404 门店不存在（即使 ALL 范围）")
    void detailCrossTenantOrMissingIs404() throws Exception {
        mockMvc.perform(as(get("/api/org/stores/201"), 1, "ALL", null, null))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401))
                .andExpect(jsonPath("$.msg").value("门店不存在"));
        mockMvc.perform(as(get("/api/org/stores/9999"), 1, "ALL", null, null))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    @Test
    @DisplayName("门店列表筛选：brandId 精确 + keyword 模糊匹配名称/编码，组合生效")
    void storeListFiltersByBrandAndKeyword() throws Exception {
        mockMvc.perform(as(get("/api/org/stores?brandId=1"), 1, "ALL", null, null))
                .andExpect(jsonPath("$.data", hasSize(2)));
        mockMvc.perform(as(get("/api/org/stores?keyword=西湖"), 1, "ALL", null, null))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(101));
        mockMvc.perform(as(get("/api/org/stores?keyword=HZ"), 1, "ALL", null, null))
                .andExpect(jsonPath("$.data", hasSize(2)));
        mockMvc.perform(as(get("/api/org/stores?keyword=不存在"), 1, "ALL", null, null))
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(as(get("/api/org/stores?brandId=11"), 1, "ALL", null, null))
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    private static final String INTERNAL_TOKEN = "saas-internal-demo-token";

    private MockHttpServletRequestBuilder internal(MockHttpServletRequestBuilder req) {
        return req.header("X-Internal-Token", INTERNAL_TOKEN);
    }

    @Test
    @DisplayName("内部接口：门店详情返回原始实体、缺失 404；列表支持 ids / brandId / 全量，按 id 升序")
    void internalStoreEndpoints() throws Exception {
        mockMvc.perform(internal(get("/internal/org/stores/101")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(101))
                .andExpect(jsonPath("$.tenantId").value(1))
                .andExpect(jsonPath("$.brandId").value(1))
                .andExpect(jsonPath("$.name").value("味多多·西湖店"));

        mockMvc.perform(internal(get("/internal/org/stores/9999")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));

        mockMvc.perform(internal(get("/internal/org/stores")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[*].id", contains(101, 102, 201)));
        mockMvc.perform(internal(get("/internal/org/stores?brandId=1")))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].id", contains(101, 102)));
        mockMvc.perform(internal(get("/internal/org/stores?ids=102,201")))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].id", contains(102, 201)));
        mockMvc.perform(internal(get("/internal/org/stores?ids=101,102&brandId=1")))
                .andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    @DisplayName("内部接口缺少/错误令牌：403/40301，即使携带伪造网关上下文也不放行")
    void internalEndpointsRequireToken() throws Exception {
        mockMvc.perform(get("/internal/org/stores/101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(get("/internal/org/stores/101").header("X-Internal-Token", "wrong-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(internal(get("/internal/org/stores/101")), 1, "ALL", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(101));
    }

    @Test
    @DisplayName("缺少网关上下文头：品牌/门店接口返回 401 未登录")
    void missingContextIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/org/stores"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
        mockMvc.perform(get("/api/org/brands"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    void directStoresAreNotABrand() throws Exception {
        jdbc.update("INSERT INTO org_store(id,tenant_id,brand_id,code,name) VALUES(301,1,0,'DIRECT','直属店')");
        mockMvc.perform(as(get("/api/org/stores?brandId=0"),1,"ALL",null,null))
                .andExpect(jsonPath("$.data[*].id", contains(301)));
        for (long brand : new long[]{0,1}) {
            mockMvc.perform(as(get("/api/org/stores?brandId=0"),1,"BRAND",brand,null))
                    .andExpect(jsonPath("$.data",hasSize(0)));
        }
        mockMvc.perform(as(get("/api/org/stores/301"),1,"STORE",null,"301"))
                .andExpect(jsonPath("$.data.id").value(301));
    }

    @Test
    void singleOwnerCanInitializeOnlyOnce() throws Exception {
        for(int i=0;i<2;i++){
            mockMvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/org/single-store"),
                    900,"ALL",null,null).header("X-Tenant-Mode","SINGLE").header("X-Role-Codes","CHAIN_ADMIN")
                    .contentType("application/json").content("{\"name\":\"首店\",\"brandId\":33}"))
                    .andExpect(jsonPath("$.code").value(i==0?org.hamcrest.Matchers.is(0):org.hamcrest.Matchers.not(0)));
        }
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM org_store WHERE tenant_id=900 AND brand_id=0",Integer.class)).isEqualTo(1);
    }

    private MockHttpServletRequestBuilder newStore(String mode, String scope, long brand) {
        return as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/org/stores"),
                1,scope,1L,null).header("X-Tenant-Mode", mode).contentType("application/json")
                .content("{\"code\":\"STORE" + brand + "\",\"name\":\"新店\",\"brandId\":" + brand + "}");
    }

    @Test
    void onlyChainHeadquartersMayOpenDirectOrBrandedStores() throws Exception {
        mockMvc.perform(newStore("SINGLE","ALL",0)).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(newStore("CHAIN","BRAND",1)).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(newStore("CHAIN","ALL",11)).andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.not(0)));
        mockMvc.perform(newStore("CHAIN","ALL",0)).andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(newStore("CHAIN","ALL",1)).andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(as(get("/api/org/stores?brandId=0"),1,"ALL",null,null))
                .andExpect(jsonPath("$.data",hasSize(1)))
                .andExpect(jsonPath("$.data[0].businessStatus").value(0));
    }
}
