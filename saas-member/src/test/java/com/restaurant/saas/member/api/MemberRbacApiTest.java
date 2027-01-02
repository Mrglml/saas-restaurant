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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 接口级 RBAC：@RequiresPermission 权限点拦截（精确/前缀通配/无权限 40301/未登录 40101）。 */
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
class MemberRbacApiTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String permissions) {
        req.header("X-User-Id", "1").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Data-Scope", "ALL");
        if (permissions != null) req.header("X-Permissions", permissions);
        return req;
    }

    @Test
    @DisplayName("只读权限 member:member:list：列表 200；写会员 40301；其他资源（分群）40301")
    void readPermissionDeniesWriteAndOtherResources() throws Exception {
        mockMvc.perform(as(get("/api/member/members").param("pageNum", "1").param("pageSize", "10"),
                        "member:member:list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(as(put("/api/member/members/1001").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"越权改名\"}"), "member:member:list"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(post("/api/member/members").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800008888\",\"name\":\"无写权限\"}"), "member:member:list"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(get("/api/member/segments"), "member:member:list"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    @DisplayName("前缀通配与 *：member:* 可写会员；marketing:* 不可访问会员接口；* 全通")
    void wildcardPermissions() throws Exception {
        mockMvc.perform(as(put("/api/member/members/1001").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"张伟\"}"), "member:*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(as(get("/api/member/members"), "marketing:*"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(put("/api/member/members/1001").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"张伟\"}"), "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("未带网关注入的用户上下文 → 40101（拦截器在业务前拒绝）")
    void requiresLogin() throws Exception {
        mockMvc.perform(get("/api/member/members"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }
}
