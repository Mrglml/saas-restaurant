package com.restaurant.saas.marketing.api;

import com.restaurant.saas.api.member.MemberFeignClient;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 接口级 RBAC（营销域）：细粒度权限点区分读/写/发券；通配与前缀生效。 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class MarketingRbacApiTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String permissions) {
        req.header("X-User-Id", "1").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Data-Scope", "ALL");
        if (permissions != null) req.header("X-Permissions", permissions);
        return req;
    }

    @Test
    @DisplayName("marketing:coupon:list：券模板列表 200；发券 40301（缺 grant）；活动列表 40301")
    void couponListPermission() throws Exception {
        mockMvc.perform(as(get("/api/marketing/coupon-templates"), "marketing:coupon:list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(as(post("/api/marketing/coupons/grant").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":1,\"memberIds\":[1001]}"), "marketing:coupon:list"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(as(get("/api/marketing/activities"), "marketing:coupon:list"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    @DisplayName("marketing:* 前缀：发券进入业务校验（缺参数 40001 而非 40301）；marketing:activity:list 可读活动")
    void prefixWildcardAndActivityList() throws Exception {
        mockMvc.perform(as(post("/api/marketing/coupons/grant").contentType(MediaType.APPLICATION_JSON)
                        .content("{}"), "marketing:*"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        mockMvc.perform(as(get("/api/marketing/activities"), "marketing:activity:list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("无权限点：如仅 trade 权限调营销接口 → 40301；未登录 → 40101")
    void forbiddenAndUnauthorized() throws Exception {
        mockMvc.perform(as(get("/api/marketing/activities"), "trade:order:list"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/marketing/activities"), null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(get("/api/marketing/activities"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }
}
