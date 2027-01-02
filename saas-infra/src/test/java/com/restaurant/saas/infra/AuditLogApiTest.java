package com.restaurant.saas.infra;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审计日志接口集成测试（CI 临时 MySQL 实例 + Flyway + MockMvc）：
 * 写入字段截断/默认值/IP 归一，查询按租户隔离与模块、方法、URI、用户名、成功标识筛选，缺上下文返回 40101。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_infra?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class AuditLogApiTest {

    private static final String TENANT = "X-Tenant-Id";
    private static final String USER = "X-User-Id";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM infra_login_log");
        jdbc.update("DELETE FROM infra_oper_log");
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    private void insertOper(Long tenantId, String module, String method, String uri) {
        jdbc.update("INSERT INTO infra_oper_log (tenant_id, user_id, module, action, method, uri, request_summary, "
                        + "response_code, cost_ms, trace_id, ip) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                tenantId, 1001L, module, method + " /" + module, method, uri, method + " " + uri, 200, 12, "t-" + uri, "127.0.0.1");
    }

    private void insertLogin(Long tenantId, String username, int success, String failReason) {
        jdbc.update("INSERT INTO infra_login_log (tenant_id, user_id, username, success, fail_reason, ip, ua) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", tenantId, 1001L, username, success, failReason, "127.0.0.1", "UA");
    }

    @Test
    @DisplayName("写登录日志：超长字段按列宽截断、::1 归一 127.0.0.1、success=1 落库")
    void recordLoginLogPersistsAndTruncates() throws Exception {
        String body = "{\"tenantId\":1,\"userId\":1001,\"username\":\"" + repeat("u", 100) + "\",\"success\":1,"
                + "\"failReason\":\"" + repeat("r", 100) + "\",\"ip\":\"::1\",\"ua\":\"" + repeat("a", 300) + "\"}";

        mockMvc.perform(post("/internal/infra/login-logs").header("X-Internal-Token", "saas-internal-demo-token")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(jdbc.queryForObject("SELECT username FROM infra_login_log", String.class))
                .isEqualTo(repeat("u", 64));
        assertThat(jdbc.queryForObject("SELECT fail_reason FROM infra_login_log", String.class))
                .isEqualTo(repeat("r", 64));
        assertThat(jdbc.queryForObject("SELECT ua FROM infra_login_log", String.class))
                .isEqualTo(repeat("a", 256));
        assertThat(jdbc.queryForObject("SELECT ip FROM infra_login_log", String.class)).isEqualTo("127.0.0.1");
        assertThat(jdbc.queryForObject("SELECT success FROM infra_login_log", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM infra_login_log", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT user_id FROM infra_login_log", Long.class)).isEqualTo(1001L);
        assertThat(jdbc.queryForObject("SELECT created_at FROM infra_login_log", java.sql.Timestamp.class)).isNotNull();
    }

    @Test
    @DisplayName("写登录日志：缺失字段按默认值落库（租户/用户归 0、success=0、reason/ip/ua 为空串）")
    void recordLoginLogDefaultsForNulls() throws Exception {
        mockMvc.perform(post("/internal/infra/login-logs").header("X-Internal-Token", "saas-internal-demo-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"u\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(jdbc.queryForObject("SELECT tenant_id FROM infra_login_log", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT user_id FROM infra_login_log", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT success FROM infra_login_log", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT fail_reason FROM infra_login_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT ip FROM infra_login_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT ua FROM infra_login_log", String.class)).isEmpty();
    }

    @Test
    @DisplayName("写操作日志：module/action/method/uri/requestSummary/traceId 截断、IPv6 回环归一、状态码耗时落库")
    void recordOperLogPersistsAndTruncates() throws Exception {
        String body = "{\"tenantId\":1,\"userId\":1001,\"module\":\"" + repeat("m", 40) + "\","
                + "\"action\":\"" + repeat("a", 100) + "\",\"method\":\"POSTEXTRA\","
                + "\"uri\":\"/" + repeat("u", 300) + "\",\"requestSummary\":\"" + repeat("s", 1500) + "\","
                + "\"responseCode\":200,\"costMs\":35,\"traceId\":\"" + repeat("t", 100) + "\","
                + "\"ip\":\"0:0:0:0:0:0:0:1\"}";

        mockMvc.perform(post("/internal/infra/oper-logs").header("X-Internal-Token", "saas-internal-demo-token")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(jdbc.queryForObject("SELECT module FROM infra_oper_log", String.class)).isEqualTo(repeat("m", 32));
        assertThat(jdbc.queryForObject("SELECT action FROM infra_oper_log", String.class)).isEqualTo(repeat("a", 64));
        assertThat(jdbc.queryForObject("SELECT method FROM infra_oper_log", String.class)).isEqualTo("POSTEXTR");
        assertThat(jdbc.queryForObject("SELECT uri FROM infra_oper_log", String.class)).isEqualTo("/" + repeat("u", 255));
        assertThat(jdbc.queryForObject("SELECT request_summary FROM infra_oper_log", String.class))
                .isEqualTo(repeat("s", 1024));
        assertThat(jdbc.queryForObject("SELECT trace_id FROM infra_oper_log", String.class)).isEqualTo(repeat("t", 64));
        assertThat(jdbc.queryForObject("SELECT ip FROM infra_oper_log", String.class)).isEqualTo("127.0.0.1");
        assertThat(jdbc.queryForObject("SELECT response_code FROM infra_oper_log", Integer.class)).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT cost_ms FROM infra_oper_log", Integer.class)).isEqualTo(35);
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM infra_oper_log", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT user_id FROM infra_oper_log", Long.class)).isEqualTo(1001L);
    }

    @Test
    @DisplayName("写操作日志：缺失字段按默认值落库（用户/状态码/耗时归 0，字符串为空串）")
    void recordOperLogDefaultsForNulls() throws Exception {
        mockMvc.perform(post("/internal/infra/oper-logs").header("X-Internal-Token", "saas-internal-demo-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(jdbc.queryForObject("SELECT user_id FROM infra_oper_log", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT module FROM infra_oper_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT action FROM infra_oper_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT method FROM infra_oper_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT uri FROM infra_oper_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT request_summary FROM infra_oper_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT trace_id FROM infra_oper_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT ip FROM infra_oper_log", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT response_code FROM infra_oper_log", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT cost_ms FROM infra_oper_log", Integer.class)).isZero();
    }

    @Test
    @DisplayName("查操作日志：仅返回本租户、按 id 倒序，module / method（忽略大小写）/ uri 模糊筛选生效")
    void operLogQueryScopedByTenantAndFilters() throws Exception {
        insertOper(1L, "trade", "POST", "/api/trade/orders");
        insertOper(1L, "trade", "PUT", "/api/trade/orders/1");
        insertOper(1L, "member", "PUT", "/api/member/tags/100");
        insertOper(2L, "trade", "POST", "/api/trade/refund");

        mockMvc.perform(get("/api/infra/oper-logs").header(TENANT, "1").header(USER, "1001").header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.list", hasSize(3)))
                .andExpect(jsonPath("$.data.list[0].uri").value("/api/member/tags/100"))
                .andExpect(jsonPath("$.data.list[0].tenantId").value(1));

        // module 精确筛选
        mockMvc.perform(get("/api/infra/oper-logs").header(TENANT, "1").header(USER, "1001").header("X-Permissions", "*")
                        .param("module", "member"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].module").value("member"));

        // method 忽略大小写归一为大写
        mockMvc.perform(get("/api/infra/oper-logs").header(TENANT, "1").header(USER, "1001").header("X-Permissions", "*")
                        .param("method", "post"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].uri").value("/api/trade/orders"));

        // uri 模糊匹配
        mockMvc.perform(get("/api/infra/oper-logs").header(TENANT, "1").header(USER, "1001").header("X-Permissions", "*")
                        .param("uri", "tags"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].method").value("PUT"));

        // 租户 2 只看到自己的记录
        mockMvc.perform(get("/api/infra/oper-logs").header(TENANT, "2").header(USER, "2001").header("X-Permissions", "*"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].uri").value("/api/trade/refund"));
    }

    @Test
    @DisplayName("查登录日志：仅返回本租户，success / username 筛选生效")
    void loginLogQueryScopedByTenantAndFilters() throws Exception {
        insertLogin(1L, "chain_admin", 1, "");
        insertLogin(1L, "chain_admin", 0, "账号或密码错误");
        insertLogin(1L, "store_admin", 1, "");
        insertLogin(2L, "chain_admin", 1, "");

        mockMvc.perform(get("/api/infra/login-logs").header(TENANT, "1").header(USER, "1001").header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.list", hasSize(3)));

        mockMvc.perform(get("/api/infra/login-logs").header(TENANT, "1").header(USER, "1001").header("X-Permissions", "*")
                        .param("success", "0"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].success").value(0))
                .andExpect(jsonPath("$.data.list[0].failReason").value("账号或密码错误"));

        mockMvc.perform(get("/api/infra/login-logs").header(TENANT, "1").header(USER, "1001").header("X-Permissions", "*")
                        .param("username", "chain"))
                .andExpect(jsonPath("$.data.total").value(2));

        mockMvc.perform(get("/api/infra/login-logs").header(TENANT, "2").header(USER, "2001").header("X-Permissions", "*"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].tenantId").value(2));
    }

    @Test
    @DisplayName("未带网关注入的用户上下文：两个查询接口均返回 401 / 40101")
    void queryRequiresUserContext() throws Exception {
        mockMvc.perform(get("/api/infra/oper-logs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));

        mockMvc.perform(get("/api/infra/login-logs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    @DisplayName("审计日志查询按权限点拦截——无 infra 权限 40301，带 * 200")
    void auditQueriesRequirePermission() throws Exception {
        String limited = "member:member:list";
        mockMvc.perform(get("/api/infra/login-logs").header(TENANT, "1").header(USER, "1001")
                        .header("X-Permissions", limited))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(get("/api/infra/oper-logs").header(TENANT, "1").header(USER, "1001")
                        .header("X-Permissions", limited))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(get("/api/infra/login-logs").header(TENANT, "1").header(USER, "1001")
                        .header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }
}
