package com.restaurant.saas.system;

import com.restaurant.saas.api.system.SystemUserAuthDTO;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.system.service.SysUserService;
import com.restaurant.saas.system.service.SystemAuthService;
import com.restaurant.saas.system.vo.UserVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Timestamp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 系统模块（认证聚合 / 用户分页 / 配置 / 角色 / 菜单 / 内部接口）集成测试：
 * CI 临时 MySQL 实例 + Flyway + MockMvc，覆盖租户+账号+角色数据范围聚合、停用/不存在租户与账号、
 * 多角色取最高数据范围与品牌门店归属、配置租户优先于平台默认、分页与筛选、内部接口协议。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_system?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.demo.init-passwords=false",
        "saas.pay.mock.enabled=true",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class SystemAuthApiTest {
    @Autowired private com.restaurant.saas.system.service.SubscriptionService billing;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void platformIsSeparateFromMerchantWildcard() throws Exception {
        mockMvc.perform(hdr(post("/api/system/billing/plan"),1).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(hdr(get("/api/system/billing"),1).header("X-Data-Scope","ALL").header("X-Role-Codes","CHAIN_ADMIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.tenants",hasSize(1)));
        jdbc.update("INSERT INTO sys_operator VALUES(2,5)");
        assertThat(authService.current(2L,5L).getPermissions()).containsExactly("billing:operator");
        com.restaurant.saas.system.service.SubscriptionService.Form f=new com.restaurant.saas.system.service.SubscriptionService.Form();
        f.code="newchain";f.name="新商户";f.password="sample-only-123";f.mode="CHAIN";
        billing.onboard(authService.current(2L,5L),f);
        SystemUserAuthDTO owner=authService.getAuthUser("newchain","admin");
        assertThat(owner.getPermissions()).contains("*","billing:no-ai","billing:no-finance");
        assertThat(owner.getPasswordHash()).doesNotContain(f.password);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void contractRenewalAndExpiry() {
        jdbc.update("INSERT INTO sys_operator VALUES(2,5)");
        com.restaurant.saas.common.context.UserContext op=authService.current(2L,5L), merchant=authService.current(1L,1L);
        com.restaurant.saas.system.service.SubscriptionService.Form f=new com.restaurant.saas.system.service.SubscriptionService.Form();
        f.name="财务版";f.price=new java.math.BigDecimal("99.99");f.finance=true;f.enabled=true;
        billing.manage(op,"plan",f);
        f.plan=jdbc.queryForObject("SELECT id FROM sys_plan WHERE name='财务版'",Long.class);
        f.months=2;f.tenant=2L;
        billing.request(merchant,f);
        assertThat(jdbc.queryForObject("SELECT amount FROM sys_contract WHERE tenant_id=1",java.math.BigDecimal.class)).isEqualByComparingTo("199.98");
        assertThat(catchThrowableOfType(()->billing.request(merchant,f),BizException.class)).isNotNull();
        f.id=jdbc.queryForObject("SELECT MAX(id) FROM sys_contract",Long.class);
        f.receipt="receipt001";
        billing.decide(op,f);
        assertThat(catchThrowableOfType(()->billing.decide(op,f),BizException.class)).isNotNull();
        assertThat(authService.current(1L,1L).getPermissions()).contains("*","billing:no-ai").doesNotContain("billing:no-finance");
        java.sql.Date end=jdbc.queryForObject("SELECT ends FROM sys_subscription WHERE tenant_id=1",java.sql.Date.class);
        billing.request(merchant,f);
        f.id=jdbc.queryForObject("SELECT MAX(id) FROM sys_contract",Long.class);
        assertThat(catchThrowableOfType(()->billing.decide(op,f),BizException.class)).isNotNull();
        f.receipt="receipt002";
        billing.decide(op,f);
        assertThat(jdbc.queryForObject("SELECT ends FROM sys_subscription WHERE tenant_id=1",java.sql.Date.class).toLocalDate()).isEqualTo(end.toLocalDate().plusMonths(2));
        billing.request(merchant,f);
        Long id=jdbc.queryForObject("SELECT MAX(id) FROM sys_contract",Long.class);
        assertThat(catchThrowableOfType(()->billing.mockPay(op,id),BizException.class)).isNotNull();
        assertThat(catchThrowableOfType(()->billing.mockPay(merchant,f.id),BizException.class)).isNotNull();
        billing.mockPay(merchant,id);
        billing.mockPay(merchant,id);
        assertThat(jdbc.queryForObject("SELECT revision FROM sys_subscription WHERE tenant_id=1",Long.class)).isEqualTo(3L);
        assertThat(jdbc.queryForObject("SELECT receipt FROM sys_contract WHERE id=?",String.class,id)).startsWith("SIM-");
        assertThat((java.math.BigDecimal)billing.view(op).get("received")).isEqualByComparingTo("399.96");
        assertThat((java.math.BigDecimal)billing.view(op).get("simulated")).isEqualByComparingTo("199.98");
        jdbc.update("UPDATE sys_subscription SET ends=CURRENT_DATE WHERE tenant_id=1");
        assertThat(authService.current(1L,1L).getPermissions()).contains("billing:no-ai","billing:no-finance");
        f.id=1L;f.enabled=false;
        billing.manage(op,"tenant",f);
        assertThat(catchThrowableOfType(()->authService.current(1L,1L),BizException.class)).isNotNull();
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SystemAuthService authService;
    @Autowired
    private SysUserService userService;

    @BeforeEach
    void resetSeedState() {
        jdbc.update("UPDATE sys_tenant SET status = 1 WHERE id IN (1, 2)");
        jdbc.update("UPDATE sys_user SET status = 1, last_login_at = NULL WHERE id IN (1, 2, 3, 4, 5) OR username = 'store_clerk_101'");
        jdbc.update("DELETE FROM sys_user_role WHERE user_id >= 100");
        jdbc.update("DELETE FROM sys_user_store WHERE user_id >= 100");
        jdbc.update("DELETE FROM sys_role WHERE id >= 100");
        jdbc.update("DELETE FROM sys_user WHERE id >= 100");
        jdbc.update("DELETE FROM sys_config WHERE tenant_id = 1 AND config_key = 'order.close.minutes'");
        jdbc.update("DELETE FROM sys_menu WHERE id >= 100");
    }

    private MockHttpServletRequestBuilder hdr(MockHttpServletRequestBuilder req, long tenantId) {
        return req.header("X-User-Id", "1").header("X-Tenant-Id", String.valueOf(tenantId))
                .header("X-Permissions", "*");
    }

    // ===================== SystemAuthService =====================

    @Test
    @DisplayName("登录鉴权聚合：连锁管理员返回租户/账号/角色/ALL 数据范围，密码哈希与展示名透传")
    void authUserForChainAdmin() {
        SystemUserAuthDTO dto = authService.getAuthUser("weiduoduo", "chain_admin");
        assertThat(dto.getUserId()).isEqualTo(1L);
        assertThat(dto.getTenantId()).isEqualTo(1L);
        assertThat(dto.getTenantCode()).isEqualTo("weiduoduo");
        assertThat(dto.getUsername()).isEqualTo("chain_admin");
        assertThat(dto.getPasswordHash()).isEqualTo("<BCrypt>");
        assertThat(dto.getDisplayName()).isEqualTo("王总（连锁管理员）");
        assertThat(dto.getStatus()).isEqualTo(1);
        assertThat(dto.getRoleCodes()).containsExactly("CHAIN_ADMIN");
        assertThat(dto.getDataScope()).isEqualTo("ALL");
        assertThat(dto.getBrandId()).isZero();
        assertThat(dto.getStoreIds()).isEmpty();
        // CHAIN_ADMIN 拥有全部权限点（*）
        assertThat(dto.getPermissions()).containsExactly("*");
    }

    @Test
    @DisplayName("品牌管理员返回 BRAND+brandId；门店店长返回 STORE+storeIds（各店对应）")
    void authUserForBrandAndStoreRoles() {
        SystemUserAuthDTO brand = authService.getAuthUser("weiduoduo", "brand_admin");
        assertThat(brand.getUserId()).isEqualTo(2L);
        assertThat(brand.getRoleCodes()).containsExactly("BRAND_ADMIN");
        assertThat(brand.getDataScope()).isEqualTo("BRAND");
        assertThat(brand.getBrandId()).isEqualTo(1L);
        assertThat(brand.getStoreIds()).isEmpty();
        // 品牌管理员：业务域读写权限齐全，不含系统管理/日志/品牌维护；连锁商品/分类属总部配置，已收回写权限
        assertThat(brand.getPermissions()).contains("marketing:activity:write", "marketing:coupon:grant",
                "member:member:write", "member:rule:push", "product:product:list", "product:category:list",
                "product:store:write", "trade:order:refund", "pay:payment:write", "marketing:reward:write");
        assertThat(brand.getPermissions()).doesNotContain("product:product:write", "product:category:write",
                "system:user:list", "system:role:list",
                "system:menu:list", "system:config:list", "infra:operlog:list", "infra:loginlog:list",
                "org:brand:write", "*");

        SystemUserAuthDTO s101 = authService.getAuthUser("weiduoduo", "store_mgr_101");
        assertThat(s101.getUserId()).isEqualTo(3L);
        assertThat(s101.getRoleCodes()).containsExactly("STORE_MANAGER");
        assertThat(s101.getDataScope()).isEqualTo("STORE");
        assertThat(s101.getStoreIds()).containsExactly(101L);
        // 门店店长：本店商品/活动/券/订单/会员只读 + 规则覆盖；无会员写、标签/分群维护、系统/日志/组织写
        assertThat(s101.getPermissions()).contains("member:member:list", "member:rule:list", "member:rule:write",
                "product:store:list", "product:store:write", "product:ai:use",
                "marketing:activity:write", "marketing:coupon:grant", "marketing:campaign:execute",
                "trade:order:list", "trade:order:refund", "trade:cart:write", "pay:payment:write");
        assertThat(s101.getPermissions()).doesNotContain("member:member:write", "member:tag:write",
                "member:segment:write", "member:rule:push", "member:level:write",
                "product:product:write", "product:category:write", "org:store:write", "org:brand:write",
                "system:user:list", "infra:operlog:list", "marketing:reward:write", "*");

        SystemUserAuthDTO s102 = authService.getAuthUser("weiduoduo", "store_mgr_102");
        assertThat(s102.getUserId()).isEqualTo(4L);
        assertThat(s102.getStoreIds()).containsExactly(102L);

        SystemUserAuthDTO boss = authService.getAuthUser("xiaochen", "boss");
        assertThat(boss.getTenantId()).isEqualTo(2L);
        assertThat(boss.getDataScope()).isEqualTo("ALL");
        assertThat(boss.getRoleCodes()).containsExactly("CHAIN_ADMIN");

        // 门店店员：STORE_SCOPE 仅本店；只读订单 + 核销，不参与任何配置/退款/会员/营销管理
        SystemUserAuthDTO clerk = authService.getAuthUser("weiduoduo", "store_clerk_101");
        assertThat(clerk.getRoleCodes()).containsExactly("STORE_CLERK");
        assertThat(clerk.getDataScope()).isEqualTo("STORE");
        assertThat(clerk.getStoreIds()).containsExactly(101L);
        assertThat(clerk.getPermissions()).contains("trade:order:list", "trade:order:verify");
        assertThat(clerk.getPermissions()).doesNotContain("trade:order:refund", "trade:order:write",
                "member:member:write", "member:member:list", "marketing:activity:write",
                "product:product:write", "product:store:write", "pay:payment:write", "*");
    }

    @Test
    @DisplayName("多角色聚合：无角色默认 STORE；STORE+CUSTOM 取 CUSTOM；再加 BRAND 取 BRAND 并带出品牌；停用角色被忽略；门店归属汇总")
    void authUserMergesMultipleRoles() {
        jdbc.update("INSERT INTO sys_user (id, tenant_id, username, password_hash, display_name) VALUES (100, 1, 'multi', 'hash', '多角色')");
        SystemUserAuthDTO none = authService.getAuthUser("weiduoduo", "multi");
        assertThat(none.getRoleCodes()).isEmpty();
        assertThat(none.getDataScope()).isEqualTo("STORE");
        assertThat(none.getBrandId()).isZero();
        assertThat(none.getStoreIds()).isEmpty();

        jdbc.update("INSERT INTO sys_role (id, tenant_id, code, name, data_scope, brand_id, status) VALUES "
                + "(100, 1, 'CUSTOM_X', '自定义范围', 'CUSTOM', 0, 1),"
                + "(101, 1, 'BRAND_X', '品牌范围', 'BRAND', 1, 1),"
                + "(102, 1, 'ALL_X', '停用超管', 'ALL', 0, 0)");
        jdbc.update("INSERT INTO sys_user_role (tenant_id, user_id, role_id) VALUES (1, 100, 3), (1, 100, 100), (1, 100, 102)");
        jdbc.update("INSERT INTO sys_user_store (tenant_id, user_id, store_id) VALUES (1, 100, 101), (1, 100, 102)");

        SystemUserAuthDTO custom = authService.getAuthUser("weiduoduo", "multi");
        assertThat(custom.getRoleCodes()).containsExactlyInAnyOrder("STORE_MANAGER", "CUSTOM_X");
        assertThat(custom.getDataScope()).isEqualTo("CUSTOM");
        assertThat(custom.getBrandId()).isZero();
        assertThat(custom.getStoreIds()).containsExactlyInAnyOrder(101L, 102L);

        jdbc.update("INSERT INTO sys_user_role (tenant_id, user_id, role_id) VALUES (1, 100, 101)");
        SystemUserAuthDTO brand = authService.getAuthUser("weiduoduo", "multi");
        assertThat(brand.getRoleCodes()).containsExactlyInAnyOrder("STORE_MANAGER", "CUSTOM_X", "BRAND_X");
        assertThat(brand.getDataScope()).isEqualTo("BRAND");
        assertThat(brand.getBrandId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("租户停用/不存在、账号不存在或属于其他租户均抛 40101；账号停用仍返回状态 0 由上层拒绝")
    void authUserErrorsAndDisabledStates() {
        jdbc.update("UPDATE sys_tenant SET status = 0 WHERE id = 2");
        BizException t1 = catchThrowableOfType(() -> authService.getAuthUser("xiaochen", "boss"), BizException.class);
        assertThat(t1.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        assertThat(t1.getMessage()).isEqualTo("租户不存在或已停用");
        BizException t2 = catchThrowableOfType(() -> authService.getAuthUser("no_such_tenant", "boss"), BizException.class);
        assertThat(t2.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());

        BizException u1 = catchThrowableOfType(() -> authService.getAuthUser("weiduoduo", "nobody"), BizException.class);
        assertThat(u1.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        assertThat(u1.getMessage()).isEqualTo("账号或密码错误");
        BizException u2 = catchThrowableOfType(() -> authService.getAuthUser("xiaochen", "chain_admin"), BizException.class);
        assertThat(u2.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());

        jdbc.update("UPDATE sys_user SET status = 0 WHERE id = 4");
        SystemUserAuthDTO disabled = authService.getAuthUser("weiduoduo", "store_mgr_102");
        assertThat(disabled.getStatus()).isZero();
        assertThat(disabled.getUserId()).isEqualTo(4L);
    }

    @Test
    @DisplayName("租户编码解析：存在返回 ID（忽略前后空格与停用状态），不存在/空返回 0")
    void resolveTenantIdRules() {
        assertThat(authService.resolveTenantId("weiduoduo")).isEqualTo(1L);
        assertThat(authService.resolveTenantId(" xiaochen ")).isEqualTo(2L);
        assertThat(authService.resolveTenantId("nope")).isZero();
        assertThat(authService.resolveTenantId(null)).isZero();
        assertThat(authService.resolveTenantId("   ")).isZero();
        jdbc.update("UPDATE sys_tenant SET status = 0 WHERE id = 2");
        assertThat(authService.resolveTenantId("xiaochen")).isEqualTo(2L);
    }

    @Test
    @DisplayName("登录成功回写 last_login_at：只更新目标账号，不存在账号静默忽略")
    void touchLoginSuccessUpdatesOnlyTarget() {
        assertThat(jdbc.queryForObject("SELECT last_login_at FROM sys_user WHERE id = 1", Timestamp.class)).isNull();
        authService.touchLoginSuccess(1L);
        assertThat(jdbc.queryForObject("SELECT last_login_at FROM sys_user WHERE id = 1", Timestamp.class)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT last_login_at FROM sys_user WHERE id = 2", Timestamp.class)).isNull();
        authService.touchLoginSuccess(99999L);
    }

    // ===================== SysUserService =====================

    @Test
    @DisplayName("用户分页：租户隔离、id 倒序、关键字匹配用户名或展示名、分页边界收敛")
    void userPageFiltersAndClamps() {
        PageResult<UserVO> all = userService.page(1L, 1, 10, null);
        assertThat(all.getTotal()).isEqualTo(5);
        assertThat(all.getList()).extracting(UserVO::getUsername)
                .containsExactly("store_clerk_101", "store_mgr_102", "store_mgr_101", "brand_admin", "chain_admin");
        UserVO first = all.getList().get(0);
        assertThat(first.getUsername()).isEqualTo("store_clerk_101");
        assertThat(first.getDisplayName()).isEqualTo("小吴（西湖店店员）");
        assertThat(first.getStatus()).isEqualTo(1);

        assertThat(userService.page(1L, 1, 10, "店长").getTotal()).isEqualTo(2);
        assertThat(userService.page(1L, 1, 10, "admin").getList())
                .extracting(UserVO::getUsername).containsExactly("brand_admin", "chain_admin");
        assertThat(userService.page(1L, 1, 10, "王总").getTotal()).isEqualTo(1);
        assertThat(userService.page(2L, 1, 10, null).getList())
                .extracting(UserVO::getUsername).containsExactly("boss");
        assertThat(userService.page(1L, 1, 10, "不存在").getTotal()).isZero();

        assertThat(userService.page(1L, 1, 0, null).getList()).hasSize(1);
        PageResult<UserVO> big = userService.page(1L, 0, 1000, null);
        assertThat(big.getList()).hasSize(5);
        assertThat(userService.page(1L, 2, 2, null).getList()).extracting(UserVO::getUsername)
                .containsExactly("store_mgr_101", "brand_admin");
    }

    // ===================== MockMvc 接口 =====================

    @Test
    @DisplayName("配置取值：租户配置优先于平台默认（tenant_id=0），无配置 404 配置不存在")
    void configPrecedence() throws Exception {
        // 平台默认
        mockMvc.perform(hdr(get("/api/system/configs/order.close.minutes"), 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value("15"));
        // 租户 1 自有配置
        mockMvc.perform(hdr(get("/api/system/configs/campaign.batch.size"), 1))
                .andExpect(jsonPath("$.data").value("200"));
        // 租户 2 无该配置 → 404
        mockMvc.perform(hdr(get("/api/system/configs/campaign.batch.size"), 2))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401))
                .andExpect(jsonPath("$.msg").value("配置不存在: campaign.batch.size"));

        // 租户 1 覆盖平台默认 → 租户 1 取 20、租户 2 仍取平台 15
        jdbc.update("INSERT INTO sys_config (tenant_id, config_key, config_value, name) VALUES (1, 'order.close.minutes', '20', '租户覆盖')");
        mockMvc.perform(hdr(get("/api/system/configs/order.close.minutes"), 1))
                .andExpect(jsonPath("$.data").value("20"));
        mockMvc.perform(hdr(get("/api/system/configs/order.close.minutes"), 2))
                .andExpect(jsonPath("$.data").value("15"));

        mockMvc.perform(hdr(get("/api/system/configs/nope.key"), 1))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    @Test
    @DisplayName("角色列表按租户隔离；菜单只返回启用项并按 parentId/sort 排序")
    void rolesAndMenus() throws Exception {
        mockMvc.perform(hdr(get("/api/system/roles"), 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(4)))
                .andExpect(jsonPath("$.data[*].code", contains("CHAIN_ADMIN", "BRAND_ADMIN", "STORE_MANAGER", "STORE_CLERK")));
        mockMvc.perform(hdr(get("/api/system/roles"), 2))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(11));

        mockMvc.perform(hdr(get("/api/system/menus"), 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(70)))
                .andExpect(jsonPath("$.data[0].id").value(1))
                .andExpect(jsonPath("$.data[?(@.id == 10)]", hasSize(1)))
                .andExpect(jsonPath("$.data[?(@.id == 68 && @.permission == 'insight:ai:use')]", hasSize(1)))
                .andExpect(jsonPath("$.data[?(@.id == 69 && @.permission == 'trade:table:list')]", hasSize(1)))
                .andExpect(jsonPath("$.data[?(@.id == 70 && @.permission == 'trade:table:write')]", hasSize(1)));

        jdbc.update("INSERT INTO sys_menu (id, parent_id, name, type, path, permission, sort, status) VALUES "
                + "(100, 0, '停用菜单', 'MENU', '/disabled', 'x:y:z', 99, 0)");
        mockMvc.perform(hdr(get("/api/system/menus"), 1))
                .andExpect(jsonPath("$.data", hasSize(70)))
                .andExpect(jsonPath("$.data[?(@.id == 100)]", hasSize(0)));
    }

    @Test
    @DisplayName("用户分页接口：返回总数与列表、不下发密码哈希，关键字筛选生效")
    void usersApi() throws Exception {
        mockMvc.perform(hdr(get("/api/system/users"), 1).param("pageNum", "1").param("pageSize", "2")
                        .param("keyword", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.list", hasSize(2)))
                .andExpect(jsonPath("$.data.list[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.list[*].username", contains("brand_admin", "chain_admin")));

        mockMvc.perform(hdr(get("/api/system/users"), 1).param("pageNum", "1").param("pageSize", "10"))
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.list", hasSize(5)));

        mockMvc.perform(hdr(get("/api/system/users"), 2))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].username").value("boss"));
    }

    private static final String INTERNAL_TOKEN = "saas-internal-demo-token";

    private MockHttpServletRequestBuilder internal(MockHttpServletRequestBuilder req) {
        return req.header("X-Internal-Token", INTERNAL_TOKEN);
    }

    @Test
    @DisplayName("内部接口：账号鉴权聚合契约（角色/数据范围）、租户解析返回纯数字、登录成功回写、失败 401/40101")
    void internalEndpoints() throws Exception {
        mockMvc.perform(internal(get("/internal/system/users/auth")).param("tenantCode", "weiduoduo").param("username", "chain_admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(1))
                .andExpect(jsonPath("$.tenantId").value(1))
                .andExpect(jsonPath("$.tenantCode").value("weiduoduo"))
                .andExpect(jsonPath("$.passwordHash").value("<BCrypt>"))
                .andExpect(jsonPath("$.roleCodes[0]").value("CHAIN_ADMIN"))
                .andExpect(jsonPath("$.dataScope").value("ALL"));

        mockMvc.perform(internal(get("/internal/system/users/auth")).param("tenantCode", "weiduoduo").param("username", "nobody"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));

        mockMvc.perform(internal(get("/internal/system/tenants/resolve")).param("tenantCode", "weiduoduo"))
                .andExpect(status().isOk())
                .andExpect(content().string("1"));

        mockMvc.perform(internal(post("/internal/system/users/1/login-success")))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT last_login_at FROM sys_user WHERE id = 1", Timestamp.class)).isNotNull();

        // 无内部令牌：403/40301
        mockMvc.perform(get("/internal/system/users/auth").param("tenantCode", "weiduoduo").param("username", "chain_admin"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    @DisplayName("系统管理接口按权限点拦截——无 system 权限 40301，带 * 200")
    void systemEndpointsRequireSystemPermission() throws Exception {
        String limited = "marketing:activity:write,member:member:list";
        mockMvc.perform(get("/api/system/users").header("X-User-Id", "3").header("X-Tenant-Id", "1")
                        .header("X-Permissions", limited))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(get("/api/system/roles").header("X-User-Id", "3").header("X-Tenant-Id", "1")
                        .header("X-Permissions", limited))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(get("/api/system/menus").header("X-User-Id", "3").header("X-Tenant-Id", "1")
                        .header("X-Permissions", limited))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mockMvc.perform(get("/api/system/users").header("X-User-Id", "1").header("X-Tenant-Id", "1")
                        .header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @org.springframework.boot.test.mock.mockito.MockBean
    private com.restaurant.saas.api.org.OrgFeignClient orgClient;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void ownerAssignsOnlyOwnStoresAndCanDisableStaff() throws Exception {
        com.restaurant.saas.api.org.OrgStoreDTO store = new com.restaurant.saas.api.org.OrgStoreDTO();
        store.setTenantId(1L);
        store.setId(101L);
        org.mockito.Mockito.when(orgClient.listStores(java.util.Collections.singletonList(101L),null))
                .thenReturn(java.util.Collections.singletonList(store));
        String path = "/api/system/staff/3/assignment";
        mockMvc.perform(hdr(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path),1)
                .header("X-Role-Codes","CHAIN_ADMIN").header("X-Data-Scope","ALL")
                .contentType("application/json").content("{\"roleId\":4,\"storeIds\":[101]}"))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(authService.current(1L,3L).getRoleCodes()).containsExactly("STORE_CLERK");
        mockMvc.perform(hdr(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path),1)
                .header("X-Role-Codes","CHAIN_ADMIN").header("X-Data-Scope","ALL")
                .contentType("application/json").content("{\"roleId\":3,\"storeIds\":[201]}"))
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.not(0)));
        assertThat(authService.current(1L,3L).getRoleCodes()).containsExactly("STORE_CLERK");
        mockMvc.perform(hdr(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/system/staff/3/status?status=0"),1)
                .header("X-Role-Codes","CHAIN_ADMIN").header("X-Data-Scope","ALL"))
                .andExpect(jsonPath("$.code").value(0));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authService.current(1L,3L))
                .isInstanceOf(com.restaurant.saas.common.exception.BizException.class);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void managerCanOnlyManageOwnClerks() throws Exception {
        mockMvc.perform(get("/api/system/staff/local?storeId=101")
                .header("X-User-Id","3").header("X-Tenant-Id","1").header("X-Data-Scope","STORE")
                .header("X-Store-Ids","101").header("X-Role-Codes","STORE_MANAGER").header("X-Permissions","system:staff:local"))
                .andExpect(jsonPath("$.data",hasSize(1))).andExpect(jsonPath("$.data[0].username").value("store_clerk_101"));
        for(long target : new long[]{4,6}) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/system/staff/"+target+"/status?status=0")
                    .header("X-User-Id","3").header("X-Tenant-Id","1").header("X-Data-Scope","STORE")
                    .header("X-Store-Ids","101").header("X-Role-Codes","STORE_MANAGER").header("X-Permissions","system:staff:local"))
                    .andExpect(jsonPath("$.code").value(target==6 ? 0 : 40001));
        }
    }
}
