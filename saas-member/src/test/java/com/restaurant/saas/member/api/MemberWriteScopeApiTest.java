package com.restaurant.saas.member.api;

import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DEF-006 会员写接口数据范围/配置写权限回归：跨店建会员/开卡/入会/签到 40301、门店改标签/等级 40301、本店写正常。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:saas_member_write_scope_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "saas.member.tag-auto-enabled=false",
        "saas.member.tag-auto-interval-ms=3600000",
        "saas.member.tag-auto-initial-delay-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class MemberWriteScopeApiTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;

    @BeforeEach
    void setUp() {
        when(orgFeignClient.getStore(anyLong())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            OrgStoreDTO s = new OrgStoreDTO();
            s.setId(id);
            s.setTenantId(1L);
            s.setBrandId(id != null && id == 201L ? 2L : 1L);
            s.setName("门店" + id);
            return s;
        });
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String scope,
                                             Long brandId, String storeIds) {
        req.header("X-User-Id", "3").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Role-Codes", "STORE_MANAGER")
                .header("X-Data-Scope", scope).header("X-Permissions", "*");
        if (brandId != null) req.header("X-Brand-Id", String.valueOf(brandId));
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    private String memberBody(String phone, String name, long registerStoreId) {
        return "{\"phone\":\"" + phone + "\",\"name\":\"" + name + "\",\"registerStoreId\":" + registerStoreId + "}";
    }

    @Test
    @DisplayName("门店跨店创建/开卡/入会 40301 且不落库；本店 101 创建成功")
    void storeCreateScopedToOwnStore() throws Exception {
        mockMvc.perform(as(post("/api/member/members").contentType(MediaType.APPLICATION_JSON)
                        .content(memberBody("13900000001", "跨店新建", 102)), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(post("/api/member/members/open-card").contentType(MediaType.APPLICATION_JSON)
                        .content(memberBody("13900000002", "跨店开卡", 102)), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(post("/api/member/members/join").contentType(MediaType.APPLICATION_JSON)
                        .content(memberBody("13900000003", "跨店入会", 102)), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member WHERE phone IN ('13900000001','13900000002','13900000003')",
                Integer.class)).isZero();

        // 本店 101 正常；未传 registerStoreId 时默认本店第一个门店
        mockMvc.perform(as(post("/api/member/members").contentType(MediaType.APPLICATION_JSON)
                        .content(memberBody("13900000004", "本店新建", 101)), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.registerStoreId").value(101));

        mockMvc.perform(as(post("/api/member/members").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000005\",\"name\":\"本店默认门店\"}"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.registerStoreId").value(101));
    }

    @Test
    @DisplayName("品牌账号只能在本品牌门店建会员：品牌 1 对品牌 2 门店 201 40301")
    void brandCreateScopedToOwnBrand() throws Exception {
        mockMvc.perform(as(post("/api/member/members").contentType(MediaType.APPLICATION_JSON)
                        .content(memberBody("13900000011", "跨品牌新建", 201)), "BRAND", 1L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(post("/api/member/members").contentType(MediaType.APPLICATION_JSON)
                        .content(memberBody("13900000012", "本品牌新建", 101)), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("跨店签到 40301 且积分不变")
    void crossStoreSignInForbidden() throws Exception {
        Integer before = jdbc.queryForObject("SELECT points FROM mem_member WHERE id = 1002", Integer.class);
        mockMvc.perform(as(post("/api/member/sign-in").param("memberId", "1002"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT points FROM mem_member WHERE id = 1002", Integer.class)).isEqualTo(before);
    }

    @Test
    @DisplayName("门店账号只读租户级配置：新建标签、修改会员等级均 40301 且不落库")
    void storeCannotManageTenantConfig() throws Exception {
        Integer tagsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM mem_tag", Integer.class);
        mockMvc.perform(as(post("/api/member/tags").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"店长越权标签\"}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_tag", Integer.class)).isEqualTo(tagsBefore);

        String oldName = jdbc.queryForObject("SELECT name FROM mem_member_level WHERE id = 1", String.class);
        mockMvc.perform(as(put("/api/member/levels/1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"店长改名等级\"}"), "STORE", null, "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT name FROM mem_member_level WHERE id = 1", String.class)).isEqualTo(oldName);
    }
}
