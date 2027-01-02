package com.restaurant.saas.member.internal;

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
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会员内部接口（供营销 Agent 多步编排）：创建分群并刷新成员快照、手动刷新，以及参数/规则校验。
 * CI 临时 MySQL 实例 + Flyway + MockMvc；会员种子 1001/1002 满足 level>=1。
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
class SegmentInternalApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String INTERNAL_TOKEN = "saas-internal-demo-token";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;

    @Test
    @DisplayName("POST /internal/member/segments：创建分群并刷新成员快照（level>=1 命中 2 人），可再手动刷新")
    void createSegmentWithSnapshotAndRefresh() throws Exception {
        String body = "{\"tenantId\":1,\"operatorId\":9001,\"name\":\"AI·内部建群测试\","
                + "\"ruleJson\":{\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}}";
        MvcResult res = mockMvc.perform(post("/internal/member/segments")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.segmentId").isNumber())
                .andExpect(jsonPath("$.count").value(2))
                .andReturn();
        JsonNode root = MAPPER.readTree(res.getResponse().getContentAsString());
        long segmentId = root.path("segmentId").asLong();
        assertThat(segmentId).isGreaterThanOrEqualTo(100L);

        Integer segCount = jdbc.queryForObject("SELECT member_count FROM mem_segment WHERE id = ? AND tenant_id = 1", Integer.class, segmentId);
        assertThat(segCount).isEqualTo(2);
        Integer members = jdbc.queryForObject("SELECT COUNT(*) FROM mem_segment_member WHERE segment_id = ?", Integer.class, segmentId);
        assertThat(members).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_segment WHERE id = ? AND name = 'AI·内部建群测试' AND updated_by = 9001",
                Integer.class, segmentId)).isEqualTo(1);

        // 手动刷新：删除一行快照成员后再次刷新恢复为 2
        jdbc.update("DELETE FROM mem_segment_member WHERE segment_id = ? AND member_id = 1002", segmentId);
        mockMvc.perform(post("/internal/member/segments/" + segmentId + "/refresh").header("X-Internal-Token", INTERNAL_TOKEN).param("tenantId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(2));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_segment_member WHERE segment_id = ?", Integer.class, segmentId)).isEqualTo(2);
    }

    @Test
    @DisplayName("内部建分群透传操作人范围——STORE 创建租户级分群 40301 不落库；BRAND 允许并刷新快照")
    void createSegmentRespectsOperatorScope() throws Exception {
        mockMvc.perform(post("/internal/member/segments")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"operatorId\":3,\"dataScope\":\"STORE\",\"storeIds\":[101],"
                                + "\"name\":\"门店越权分群\",\"ruleJson\":{\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_segment WHERE name = '门店越权分群'", Integer.class)).isZero();

        mockMvc.perform(post("/internal/member/segments")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"operatorId\":2,\"dataScope\":\"BRAND\",\"brandId\":1,"
                                + "\"name\":\"品牌Agent分群\",\"ruleJson\":{\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.segmentId").isNumber())
                .andExpect(jsonPath("$.count").value(2));
    }

    @Test
    @DisplayName("参数与规则校验：缺 tenantId / 空名称 / 非法规则字段 / 空规则 40001；刷新不存在分群 40401")
    void validationErrors() throws Exception {
        mockMvc.perform(post("/internal/member/segments")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"缺租户\",\"ruleJson\":{\"and\":[]}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        mockMvc.perform(post("/internal/member/segments")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"name\":\"\",\"ruleJson\":{\"and\":[]}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        mockMvc.perform(post("/internal/member/segments")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"name\":\"非法字段\",\"ruleJson\":{\"and\":[{\"field\":\"nope\",\"op\":\">=\",\"value\":1}]}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        mockMvc.perform(post("/internal/member/segments")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1,\"name\":\"空规则\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        mockMvc.perform(post("/internal/member/segments/99999/refresh").header("X-Internal-Token", INTERNAL_TOKEN).param("tenantId", "1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
        mockMvc.perform(post("/internal/member/segments/99999/refresh").param("tenantId", "1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }
}
