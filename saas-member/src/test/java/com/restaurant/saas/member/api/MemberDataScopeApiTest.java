package com.restaurant.saas.member.api;

import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会员数据范围测试（列表/详情/写路径 + 打标/流水）：
 * CI 临时 MySQL 实例 + Flyway 种子（会员 1001 西湖店 101 / 1002 滨江店 102，均品牌 1）；Org/Marketing Feign Mock。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_member?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.member.tag-auto-enabled=false",
        "saas.member.tag-auto-interval-ms=3600000",
        "saas.member.tag-auto-initial-delay-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class MemberDataScopeApiTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;

    @Autowired
    private com.restaurant.saas.member.service.MemberService members;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void walletLedgerIsIdempotentAndScoped() throws Exception {
        com.restaurant.saas.member.dto.InternalDtos.BalanceReq r = new com.restaurant.saas.member.dto.InternalDtos.BalanceReq();
        r.setTenantId(1L);
        r.setMemberId(1001L);
        r.setBizNo("wallet-test-1");
        r.setBizType("ORDER_PAY");
        r.setAmount(new java.math.BigDecimal("-3.25"));
        jdbc.update("UPDATE mem_member SET balance=10 WHERE id=1001");
        members.balanceAdd(r);
        org.assertj.core.api.Assertions.assertThat(members.balanceAdd(r).getBalance()).isEqualByComparingTo("6.75");
        mockMvc.perform(as(get("/api/member/members/1001/balance-logs"),"STORE",null,"101"))
                .andExpect(jsonPath("$.data.list[0].balanceDelta").value(-3.25));
        mockMvc.perform(as(get("/api/member/members/1001/balance-logs"),"STORE",null,"102"))
                .andExpect(status().isForbidden());
        r.setAmount(new java.math.BigDecimal("-2"));
        org.junit.jupiter.api.Assertions.assertThrows(com.restaurant.saas.common.exception.BizException.class,()->members.balanceAdd(r));
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String scope,
                                             Long brandId, String storeIds) {
        req.header("X-User-Id", "1").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Data-Scope", scope).header("X-Permissions", "*");
        if (brandId != null) req.header("X-Brand-Id", String.valueOf(brandId));
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    @Test
    @DisplayName("门店店长会员列表仅本店会员（101→1001；102→1002）")
    void storeManagerListsOnlyOwnStoreMembers() throws Exception {
        mockMvc.perform(as(get("/api/member/members").param("pageNum", "1").param("pageSize", "50"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list", hasSize(1)))
                .andExpect(jsonPath("$.data.list[0].id").value(1001));
        mockMvc.perform(as(get("/api/member/members").param("pageNum", "1").param("pageSize", "50"), "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(1002));
        // CUSTOM 与 STORE 规则一致；无门店直接空页
        mockMvc.perform(as(get("/api/member/members"), "CUSTOM", null, "102"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(1002));
        mockMvc.perform(as(get("/api/member/members"), "STORE", null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    @DisplayName("连锁(ALL)/品牌(BRAND 1) 返回 1001+1002，其他品牌为空")
    void chainAndBrandSeeInScopeMembers() throws Exception {
        mockMvc.perform(as(get("/api/member/members"), "ALL", null, null))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.list[*].id", contains(1002, 1001)));
        mockMvc.perform(as(get("/api/member/members"), "BRAND", 1L, null))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.list[*].id", contains(1002, 1001)));
        mockMvc.perform(as(get("/api/member/members"), "BRAND", 2L, null))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(as(get("/api/member/members"), "BRAND", null, null))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    @DisplayName("跨店会员详情 40301；本店详情 200")
    void crossStoreDetailForbidden() throws Exception {
        mockMvc.perform(as(get("/api/member/members/1002"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/member/members/1001"), "STORE", null, "102"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/member/members/1001"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1001))
                .andExpect(jsonPath("$.data.name").value("张伟"));
        // BRAND 跨品牌也拒绝；ALL/本品牌可访问
        mockMvc.perform(as(get("/api/member/members/1001"), "BRAND", 2L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/member/members/1001"), "BRAND", 1L, null))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/member/members/1002"), "ALL", null, null))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("跨店改资料 40301 且库内数据未变")
    void crossStoreUpdateForbiddenAndUnchanged() throws Exception {
        mockMvc.perform(as(put("/api/member/members/1002").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"越权改名\"}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT name FROM mem_member WHERE id = 1002", String.class))
                .isEqualTo("李娜");

        mockMvc.perform(as(put("/api/member/members/1002").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"越权改名2\"}"), "BRAND", 2L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT name FROM mem_member WHERE id = 1002", String.class))
                .isEqualTo("李娜");
    }

    @Test
    @DisplayName("跨店调积分 40301、积分未变；跨店流水/打标同样 40301")
    void crossStoreAdjustPointsForbidden() throws Exception {
        mockMvc.perform(as(post("/api/member/members/1002/points/adjust").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delta\":10,\"remark\":\"越权调分\"}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT points FROM mem_member WHERE id = 1002", Integer.class)).isZero();

        mockMvc.perform(as(get("/api/member/members/1002/points-logs"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/member/members/1002/balance-logs"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(post("/api/member/members/1002/tags").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tagIds\":[1]}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member_tag WHERE member_id = 1002 AND tag_id = 1",
                Integer.class)).isZero();
    }

    @Test
    @DisplayName("门店可分群/标签元数据只读，分群人数与预览按本店会员收敛，门店不可管理分群")
    void storeSegmentsScopedAndReadOnly() throws Exception {
        // 标签为租户级字典（不含会员明细）
        mockMvc.perform(as(get("/api/member/tags"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        // 分群列表可读但 memberCount 按本店范围实时计算（种子分群 1 命中 1001/1002 → 本店各 1）
        mockMvc.perform(as(get("/api/member/segments"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(2))
                .andExpect(jsonPath("$.data[*].memberCount", contains(0, 1)));
        mockMvc.perform(as(get("/api/member/segments"), "STORE", null, "103"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].memberCount", contains(0, 0)));
        // 门店不可刷新/新建租户级分群
        mockMvc.perform(as(post("/api/member/segments/1/refresh"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(post("/api/member/segments").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"门店自建\",\"ruleJson\":{\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}}"),
                "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        // 预览：门店 101 只统计本店会员（1001 等级2 命中；102 的会员不计）
        mockMvc.perform(as(post("/api/member/segments/preview").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ruleJson\":{\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}}"),
                "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(1));
        mockMvc.perform(as(post("/api/member/segments/preview").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ruleJson\":{\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}}"),
                "STORE", null, "102"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(1));
    }
}
