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
import org.springframework.test.annotation.DirtiesContext;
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
 * 会员写接口数据范围与配置权限测试：跨店建会员/开卡/入会/签到 40301、门店改标签/等级 40301、本店写正常。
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
    @DisplayName("会员品牌归属：品牌渠道未传门店入会归品牌级(register_store_id=0)；门店入会归门店所属品牌")
    void brandAttributionOnJoin() throws Exception {
        mockMvc.perform(as(post("/api/member/members/join").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000021\",\"name\":\"品牌级入会\"}"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.registerStoreId").value(0));
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE phone = '13900000021'", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT register_store_id FROM mem_member WHERE phone = '13900000021'", Long.class))
                .isZero();

        // 门店店长未传门店：默认本店 101，品牌归属 1
        mockMvc.perform(as(post("/api/member/members").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000022\",\"name\":\"门店默认归属\"}"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE phone = '13900000022'", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT register_store_id FROM mem_member WHERE phone = '13900000022'", Long.class))
                .isEqualTo(101L);
    }

    @Test
    @DisplayName("重复入会不覆盖已有品牌：历史空缺品牌可补全，已归品牌 A 的会员从品牌 B 入会 40301 且归属不变")
    void existingMemberBrandNotOverwritten() throws Exception {
        jdbc.update("INSERT INTO mem_member (tenant_id, brand_id, phone, phone_mask, name, register_store_id, invite_code, status) "
                + "VALUES (1, 0, '13900000031', '139****0031', '历史空品牌', 101, 'LEGACY31', 1)");
        mockMvc.perform(as(post("/api/member/members/join").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000031\",\"name\":\"补全品牌\"}"), "BRAND", 1L, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE phone = '13900000031'", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT register_store_id FROM mem_member WHERE phone = '13900000031'", Long.class))
                .isEqualTo(101L);

        // 空缺品牌会员若已登记在品牌 1 门店（101），品牌 2 不得补全/认领，40301 且保持空缺
        jdbc.update("INSERT INTO mem_member (tenant_id, brand_id, phone, phone_mask, name, register_store_id, invite_code, status) "
                + "VALUES (1, 0, '13900000033', '139****0033', '历史空品牌二', 101, 'LEGACY33', 1)");
        mockMvc.perform(as(post("/api/member/members/join").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000033\",\"name\":\"跨品牌认领\"}"), "BRAND", 2L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE phone = '13900000033'", Long.class))
                .isZero();

        // 已归属品牌 1 的会员从品牌 2 入会：幂等入会也必须 40301，品牌与门店归属保持不变
        jdbc.update("INSERT INTO mem_member (tenant_id, brand_id, phone, phone_mask, name, register_store_id, invite_code, status) "
                + "VALUES (1, 1, '13900000032', '139****0032', '品牌一会员', 101, 'BRANDA32', 1)");
        mockMvc.perform(as(post("/api/member/members/join").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000032\",\"name\":\"跨品牌入会\"}"), "BRAND", 2L, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE phone = '13900000032'", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT register_store_id FROM mem_member WHERE phone = '13900000032'", Long.class))
                .isEqualTo(101L);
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
