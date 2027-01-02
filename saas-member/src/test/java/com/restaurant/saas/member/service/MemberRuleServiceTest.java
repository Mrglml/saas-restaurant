package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.entity.MemMemberRuleAudit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

/**
 * 会员规则集成测试：CI 临时 MySQL 实例 + Flyway 落库，仅组织 Feign 被 Mock。
 * 覆盖：DEFAULT &lt; TENANT &lt; BRAND &lt; STORE 生效合并、缓存命中与失效、写入 upsert + 审计、
 * 门店覆盖与重置、写/读访问控制、强制下发（TENANT/BRAND/STORE）对下层覆盖的清理、参数校验与事务原子性、审计分页隔离。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_member?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class MemberRuleServiceTest {

    private static final Long TENANT = 1L;
    private static final Long BRAND_A = 11L;
    private static final Long BRAND_B = 12L;
    private static final Long STORE_A1 = 101L;
    private static final Long STORE_A2 = 102L;
    private static final Long STORE_B1 = 103L;

    @Autowired
    private MemberRuleService ruleService;
    @Autowired
    private RuleEffectiveService effectiveService;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mem_member_rule_audit");
        jdbc.update("DELETE FROM mem_member_rule");

        // 标准种子：租户默认 7 条 + 门店 101 覆盖折扣
        insertRule(TENANT, "TENANT", TENANT, "MEMBER.DISCOUNT", "0.95");
        insertRule(TENANT, "TENANT", TENANT, "POINT.EARN_PER_YUAN", "1");
        insertRule(TENANT, "TENANT", TENANT, "POINT.MAX_DEDUCT_RATE", "0.50");
        insertRule(TENANT, "TENANT", TENANT, "POINT.DEDUCT_PER_POINT", "0.01");
        insertRule(TENANT, "TENANT", TENANT, "POINT.EXPIRE_DAYS", "365");
        insertRule(TENANT, "TENANT", TENANT, "GROWTH.PER_YUAN", "1");
        insertRule(TENANT, "TENANT", TENANT, "SIGN_IN.POINTS", "5");
        insertRule(TENANT, "STORE", STORE_A1, "MEMBER.DISCOUNT", "0.90");

        effectiveService.invalidateTenant(TENANT);
        effectiveService.invalidateTenant(2L);

        mockStore(STORE_A1, TENANT, BRAND_A);
        mockStore(STORE_A2, TENANT, BRAND_A);
        mockStore(STORE_B1, TENANT, BRAND_B);
        mockStore(201L, 2L, 21L);
        when(orgFeignClient.listStores(isNull(), eq(BRAND_A)))
                .thenReturn(Arrays.asList(store(STORE_A1, TENANT, BRAND_A), store(STORE_A2, TENANT, BRAND_A)));
        when(orgFeignClient.listStores(isNull(), eq(BRAND_B)))
                .thenReturn(Collections.singletonList(store(STORE_B1, TENANT, BRAND_B)));
    }

    // ===================== 工具 =====================

    private void insertRule(Long tenantId, String scopeType, Long scopeId, String key, String value) {
        jdbc.update("INSERT INTO mem_member_rule (tenant_id, scope_type, scope_id, rule_key, rule_value, version, updated_by, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,1,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                tenantId, scopeType, scopeId, key, value);
    }

    private static OrgStoreDTO store(Long id, Long tenantId, Long brandId) {
        OrgStoreDTO s = new OrgStoreDTO();
        s.setId(id);
        s.setTenantId(tenantId);
        s.setBrandId(brandId);
        return s;
    }

    private void mockStore(Long id, Long tenantId, Long brandId) {
        when(orgFeignClient.getStore(id)).thenReturn(store(id, tenantId, brandId));
    }

    private static UserContext ctx(Long tenantId, String scope, Long userId, Long brandId, Long... storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(userId);
        c.setDataScope(scope);
        c.setBrandId(brandId);
        c.setStoreIds(storeIds == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(storeIds)));
        return c;
    }

    private static UserContext chainAdmin() {
        return ctx(TENANT, "ALL", 1L, null);
    }

    private static RuleDtos.RuleItem item(String key, String value) {
        RuleDtos.RuleItem i = new RuleDtos.RuleItem();
        i.setRuleKey(key);
        i.setRuleValue(value);
        return i;
    }

    private static RuleDtos.SetRulesReq setReq(String scopeType, Long scopeId, RuleDtos.RuleItem... items) {
        RuleDtos.SetRulesReq r = new RuleDtos.SetRulesReq();
        r.setScopeType(scopeType);
        r.setScopeId(scopeId);
        r.setItems(new ArrayList<>(Arrays.asList(items)));
        return r;
    }

    private RuleDtos.RuleItemVO effective(Long tenantId, Long brandId, Long storeId, String key) {
        Map<String, RuleDtos.RuleItemVO> m = effectiveService.get(tenantId, brandId, storeId);
        return m.get(key);
    }

    private static void assertRule(RuleDtos.RuleItemVO vo, String value, String source) {
        assertThat(vo).isNotNull();
        assertThat(vo.getValue()).isEqualTo(value);
        assertThat(vo.getSource()).isEqualTo(source);
    }

    // ===================== 生效合并 =====================

    @Test
    @DisplayName("生效规则：STORE > BRAND > TENANT > DEFAULT 逐层覆盖；无配置租户走 DEFAULT")
    void effectiveLayersOverrideAndInherit() {
        // 门店 101 有 STORE 覆盖
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.90", "STORE");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("GROWTH.PER_YUAN"), "1", "TENANT");
        // 门店 102（同品牌无门店覆盖）走 TENANT 默认
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("MEMBER.DISCOUNT"), "0.95", "TENANT");

        // BRAND 11 层覆盖折扣与积分抵扣上限
        ruleService.setRules(chainAdmin(), setReq("BRAND", BRAND_A,
                item("MEMBER.DISCOUNT", "0.85"), item("POINT.MAX_DEDUCT_RATE", "0.30")));

        // 门店 101 仍以 STORE 优先；门店 102 命中 BRAND；品牌 12 的门店 103 不受品牌 11 影响
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.90", "STORE");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("MEMBER.DISCOUNT"), "0.85", "BRAND");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("POINT.MAX_DEDUCT_RATE"), "0.30", "BRAND");
        assertRule(effectiveService.get(TENANT, BRAND_B, STORE_B1).get("MEMBER.DISCOUNT"), "0.95", "TENANT");
        assertRule(effectiveService.get(TENANT, BRAND_B, STORE_B1).get("POINT.MAX_DEDUCT_RATE"), "0.50", "TENANT");

        // effective(ctx, storeId)：ALL 角色按门店反查品牌；BRAND 角色不传 storeId 按自身品牌
        RuleDtos.EffectiveVO api = ruleService.effective(chainAdmin(), STORE_A2);
        assertThat(api.getStoreId()).isEqualTo(STORE_A2);
        assertThat(api.getRules().get("MEMBER.DISCOUNT").getValue()).isEqualTo("0.85");
        assertThat(api.getRules().get("MEMBER.DISCOUNT").getSource()).isEqualTo("BRAND");

        UserContext brandAdmin = ctx(TENANT, "BRAND", 2L, BRAND_A);
        RuleDtos.EffectiveVO brandView = ruleService.effective(brandAdmin, null);
        assertThat(brandView.getRules().get("MEMBER.DISCOUNT").getValue()).isEqualTo("0.85");
        assertThat(brandView.getRules().get("MEMBER.DISCOUNT").getSource()).isEqualTo("BRAND");

        // 租户 2 无任何配置行 → 全部 DEFAULT
        Map<String, RuleDtos.RuleItemVO> tenant2 = effectiveService.get(2L, 21L, 201L);
        assertThat(tenant2).hasSize(7);
        assertRule(tenant2.get("MEMBER.DISCOUNT"), "0.95", "DEFAULT");
        assertThat(tenant2.get("MEMBER.DISCOUNT").getVersion()).isZero();
    }

    @Test
    @DisplayName("生效缓存：命中不查库；写路径主动失效；直接改库需显式 invalidateTenant 才刷新")
    void effectiveCacheInvalidatedOnWrite() {
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.90", "STORE");

        // 绕过服务直接改库：缓存未失效前仍读旧值
        jdbc.update("UPDATE mem_member_rule SET rule_value = '0.80' WHERE tenant_id = 1 AND scope_type = 'STORE' AND scope_id = 101 AND rule_key = 'MEMBER.DISCOUNT'");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.90", "STORE");

        effectiveService.invalidateTenant(2L); // 失效其他租户不影响本租户
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.90", "STORE");

        effectiveService.invalidateTenant(TENANT);
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.80", "STORE");

        // 通过服务写入后立即失效缓存
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_A1, item("MEMBER.DISCOUNT", "0.85")));
        RuleDtos.RuleItemVO updated = effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT");
        assertRule(updated, "0.85", "STORE");
        assertThat(updated.getVersion()).isEqualTo(2);
    }

    // ===================== 写入与审计 =====================

    @Test
    @DisplayName("设置规则：同 key 重复写版本递增，每次写一条审计；rawList 按 scope 返回")
    void setRulesUpsertAndAudit() {
        RuleDtos.SetResultVO r1 = ruleService.setRules(chainAdmin(), setReq("TENANT", null, item("MEMBER.DISCOUNT", "0.97")));
        assertThat(r1.getScopeType()).isEqualTo("TENANT");
        assertThat(r1.getScopeId()).isEqualTo(TENANT);
        assertThat(r1.getItems()).hasSize(1);
        assertThat(r1.getItems().get(0).getVersion()).isEqualTo(2);

        RuleDtos.SetResultVO r2 = ruleService.setRules(chainAdmin(), setReq("TENANT", null,
                item("MEMBER.DISCOUNT", "0.96"), item("SIGN_IN.POINTS", "10")));
        assertThat(r2.getItems()).hasSize(2);
        assertThat(r2.getItems().get(0).getVersion()).isEqualTo(3);
        assertThat(r2.getItems().get(1).getVersion()).isEqualTo(2);
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("MEMBER.DISCOUNT"), "0.96", "TENANT");
        assertRule(effectiveService.get(TENANT, null, null).get("SIGN_IN.POINTS"), "10", "TENANT");

        List<MemMemberRuleAudit> audits = jdbc.query(
                "SELECT scope_type, scope_id, rule_key, action, old_value, new_value, removed_store_overrides, operator_id "
                        + "FROM mem_member_rule_audit ORDER BY id",
                (rs, i) -> {
                    MemMemberRuleAudit a = new MemMemberRuleAudit();
                    a.setScopeType(rs.getString(1));
                    a.setScopeId(rs.getLong(2));
                    a.setRuleKey(rs.getString(3));
                    a.setAction(rs.getString(4));
                    a.setOldValue(rs.getString(5));
                    a.setNewValue(rs.getString(6));
                    a.setRemovedStoreOverrides(rs.getInt(7));
                    a.setOperatorId(rs.getLong(8));
                    return a;
                });
        assertThat(audits).hasSize(3);
        assertThat(audits.get(0).getAction()).isEqualTo("SET_DEFAULT");
        assertThat(audits.get(0).getOldValue()).isEqualTo("0.95");
        assertThat(audits.get(0).getNewValue()).isEqualTo("0.97");
        assertThat(audits.get(0).getOperatorId()).isEqualTo(1L);
        assertThat(audits.get(1).getOldValue()).isEqualTo("0.97");
        assertThat(audits.get(1).getNewValue()).isEqualTo("0.96");
        assertThat(audits.get(2).getRuleKey()).isEqualTo("SIGN_IN.POINTS");
        assertThat(audits.get(2).getOldValue()).isEqualTo("5");
        assertThat(audits.get(2).getNewValue()).isEqualTo("10");

        List<RuleDtos.RawRuleVO> raw = ruleService.rawList(chainAdmin(), "TENANT", null);
        assertThat(raw).hasSize(7);
        RuleDtos.RawRuleVO discount = raw.stream().filter(x -> "MEMBER.DISCOUNT".equals(x.getRuleKey())).findFirst().orElse(null);
        assertThat(discount).isNotNull();
        assertThat(discount.getRuleValue()).isEqualTo("0.96");
        assertThat(discount.getVersion()).isEqualTo(3);

        List<RuleDtos.RawRuleVO> storeRaw = ruleService.rawList(ctx(TENANT, "STORE", 5L, null, STORE_A1), "STORE", STORE_A1);
        assertThat(storeRaw).hasSize(1);
        assertThat(storeRaw.get(0).getScopeType()).isEqualTo("STORE");
    }

    @Test
    @DisplayName("门店覆盖与重置：OVERRIDE 新增门店行（租户默认不变），deleteRule 删覆盖回落 TENANT，重复删返回 false")
    void storeOverrideWriteAndReset() {
        UserContext storeMgr = ctx(TENANT, "STORE", 5L, null, STORE_A1);
        RuleDtos.SetResultVO res = ruleService.setRules(storeMgr, setReq("STORE", STORE_A1, item("GROWTH.PER_YUAN", "2")));
        assertThat(res.getItems().get(0).getVersion()).isEqualTo(1);

        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("GROWTH.PER_YUAN"), "2", "STORE");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("GROWTH.PER_YUAN"), "1", "TENANT");
        assertThat(jdbc.queryForObject("SELECT action FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("OVERRIDE");

        assertThat(ruleService.deleteRule(storeMgr, "STORE", STORE_A1, "GROWTH.PER_YUAN")).isTrue();
        assertThat(ruleService.deleteRule(storeMgr, "STORE", STORE_A1, "GROWTH.PER_YUAN")).isFalse();
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("GROWTH.PER_YUAN"), "1", "TENANT");
        assertThat(jdbc.queryForObject("SELECT action FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("RESET");
        assertThat(jdbc.queryForObject("SELECT old_value FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("2");
        assertThat(jdbc.queryForObject("SELECT new_value FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", String.class))
                .isNull();
    }

    @Test
    @DisplayName("参数校验：非法 scopeType/ruleKey/取值/空 items → 40001；多 item 部分非法整批回滚不留半条")
    void validationAndAtomicity() {
        UserContext admin = chainAdmin();

        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("REGION", 1L, item("MEMBER.DISCOUNT", "0.9"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null)),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("FOO.BAR", "1"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("MEMBER.DISCOUNT", " "))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("MEMBER.DISCOUNT", "1.20"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("MEMBER.DISCOUNT", "0.123"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("MEMBER.DISCOUNT", "abc"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("POINT.EARN_PER_YUAN", "-1"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("POINT.EARN_PER_YUAN", "1.5"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("POINT.EXPIRE_DAYS", "4000"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("SIGN_IN_POINTS", "101"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("TENANT", null, item("POINT.DEDUCT_PER_POINT", "0.00"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(admin, setReq("STORE", null, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 第一条合法、第二条非法：事务回滚，第一处变更与审计都不落库
        BizException mixed = catchThrowableOfType(() -> ruleService.setRules(admin,
                setReq("TENANT", null, item("GROWTH.PER_YUAN", "3"), item("MEMBER.DISCOUNT", "9.99"))), BizException.class);
        assertThat(mixed.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(jdbc.queryForObject("SELECT rule_value FROM mem_member_rule WHERE tenant_id=1 AND scope_type='TENANT' AND rule_key='GROWTH.PER_YUAN'", String.class))
                .isEqualTo("1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member_rule_audit", Integer.class)).isZero();

        assertThat(catchThrowableOfType(() -> ruleService.deleteRule(admin, "STORE", STORE_A1, "FOO.BAR"), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.deleteRule(admin, "REGION", 1L, "MEMBER.DISCOUNT"), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }

    @Test
    @DisplayName("数据范围：门店只能管本店；品牌只能管本品牌；租户默认仅连锁管理员；越权 40301")
    void accessControl() {
        UserContext storeMgr = ctx(TENANT, "STORE", 5L, null, STORE_A1);
        UserContext brandAdmin = ctx(TENANT, "BRAND", 2L, BRAND_A);

        assertThat(catchThrowableOfType(() -> ruleService.setRules(storeMgr, setReq("STORE", STORE_A2, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.deleteRule(storeMgr, "STORE", STORE_A2, "MEMBER.DISCOUNT"),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(storeMgr, setReq("TENANT", null, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.forcePush(storeMgr, setReq("TENANT", null, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.effective(storeMgr, STORE_A2), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.rawList(storeMgr, "BRAND", BRAND_A), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
        // 门店可读本店覆盖、可读租户默认
        assertThat(ruleService.rawList(storeMgr, "STORE", STORE_A1)).hasSize(1);
        assertThat(ruleService.rawList(storeMgr, "TENANT", null)).hasSize(7);

        assertThat(catchThrowableOfType(() -> ruleService.setRules(brandAdmin, setReq("BRAND", BRAND_B, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.setRules(brandAdmin, setReq("TENANT", null, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.forcePush(brandAdmin, setReq("STORE", STORE_B1, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.forcePush(brandAdmin, setReq("BRAND", BRAND_B, item("GROWTH.PER_YUAN", "2"))),
                BizException.class).getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.rawList(brandAdmin, "BRAND", BRAND_B), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(catchThrowableOfType(() -> ruleService.rawList(brandAdmin, "STORE", STORE_B1), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
        // 品牌可管本品牌与本品牌门店
        assertThat(ruleService.setRules(brandAdmin, setReq("BRAND", BRAND_A, item("GROWTH.PER_YUAN", "2"))).getItems().get(0).getVersion())
                .isEqualTo(1);
        assertThat(ruleService.setRules(brandAdmin, setReq("STORE", STORE_A2, item("GROWTH.PER_YUAN", "3"))).getItems().get(0).getVersion())
                .isEqualTo(1);
        assertThat(ruleService.rawList(brandAdmin, "STORE", STORE_A1)).hasSize(1);
    }

    // ===================== 强制下发 =====================

    @Test
    @DisplayName("租户强制下发：写 TENANT 默认并清理该 key 的所有 BRAND/STORE 覆盖，审计记录清理条数")
    void forcePushTenantClearsLowerOverrides() {
        ruleService.setRules(chainAdmin(), setReq("BRAND", BRAND_A,
                item("MEMBER.DISCOUNT", "0.85"), item("POINT.MAX_DEDUCT_RATE", "0.30")));

        RuleDtos.ForcePushVO vo = ruleService.forcePush(chainAdmin(), setReq("TENANT", null, item("MEMBER.DISCOUNT", "0.93")));
        // 清理：STORE 101 覆盖 1 条 + BRAND 11 的 DISCOUNT 覆盖 1 条，均计入 removedOverrides
        assertThat(vo.getRemovedOverrides()).isEqualTo(2);
        assertThat(vo.getVersion()).isEqualTo(2);

        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.93", "TENANT");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("MEMBER.DISCOUNT"), "0.93", "TENANT");
        // 未被点名的 key 的品牌覆盖保留
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("POINT.MAX_DEDUCT_RATE"), "0.30", "BRAND");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member_rule WHERE scope_type='STORE' AND scope_id=101 AND rule_key='MEMBER.DISCOUNT'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member_rule WHERE scope_type='BRAND' AND scope_id=11 AND rule_key='MEMBER.DISCOUNT'",
                Integer.class)).isZero();

        String action = jdbc.queryForObject("SELECT action FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", String.class);
        assertThat(action).isEqualTo("FORCE_PUSH");
        assertThat(jdbc.queryForObject("SELECT removed_store_overrides FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", Integer.class))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("品牌强制下发：按品牌下门店清 STORE 覆盖，不动其他品牌门店；org 不可用 → 50301")
    void forcePushBrandClearsItsStoreOverrides() {
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_A2, item("MEMBER.DISCOUNT", "0.88")));
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_B1, item("MEMBER.DISCOUNT", "0.87")));

        UserContext brandAdmin = ctx(TENANT, "BRAND", 2L, BRAND_A);
        RuleDtos.ForcePushVO vo = ruleService.forcePush(brandAdmin, setReq("BRAND", BRAND_A, item("MEMBER.DISCOUNT", "0.86")));
        assertThat(vo.getRemovedOverrides()).isEqualTo(2); // 门店 101 + 102
        assertThat(vo.getVersion()).isEqualTo(1);

        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.86", "BRAND");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A2).get("MEMBER.DISCOUNT"), "0.86", "BRAND");
        // 品牌 12 的门店 103 覆盖保留
        assertRule(effectiveService.get(TENANT, BRAND_B, STORE_B1).get("MEMBER.DISCOUNT"), "0.87", "STORE");
        assertThat(jdbc.queryForObject("SELECT removed_store_overrides FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", Integer.class))
                .isEqualTo(2);

        when(orgFeignClient.listStores(isNull(), eq(BRAND_B))).thenThrow(new RuntimeException("org down"));
        BizException ex = catchThrowableOfType(() -> ruleService.forcePush(chainAdmin(),
                setReq("BRAND", BRAND_B, item("MEMBER.DISCOUNT", "0.80"))), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        // 失败不改数据
        assertRule(effectiveService.get(TENANT, BRAND_B, STORE_B1).get("MEMBER.DISCOUNT"), "0.87", "STORE");
    }

    @Test
    @DisplayName("门店强制下发：清除本店覆盖（可指定 keys，空表示清全部），生效回落上级")
    void forcePushStoreClearsOverride() {
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_A1, item("GROWTH.PER_YUAN", "2")));
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.90", "STORE");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("GROWTH.PER_YUAN"), "2", "STORE");

        UserContext storeMgr = ctx(TENANT, "STORE", 5L, null, STORE_A1);
        RuleDtos.ForcePushVO partial = ruleService.forcePush(storeMgr, setReq("STORE", STORE_A1, item("MEMBER.DISCOUNT", "0.90")));
        assertThat(partial.getRemovedOverrides()).isEqualTo(1);
        assertThat(partial.getVersion()).isZero();
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("MEMBER.DISCOUNT"), "0.95", "TENANT");
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("GROWTH.PER_YUAN"), "2", "STORE");

        RuleDtos.ForcePushVO all = ruleService.forcePush(storeMgr, setReq("STORE", STORE_A1));
        assertThat(all.getRemovedOverrides()).isEqualTo(1);
        assertRule(effectiveService.get(TENANT, BRAND_A, STORE_A1).get("GROWTH.PER_YUAN"), "1", "TENANT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member_rule WHERE scope_type='STORE' AND scope_id=101", Integer.class))
                .isZero();

        // 无可清理项也写一条 FORCE_PUSH 审计（key=*）
        RuleDtos.ForcePushVO none = ruleService.forcePush(storeMgr, setReq("STORE", STORE_A1));
        assertThat(none.getRemovedOverrides()).isZero();
        assertThat(jdbc.queryForObject("SELECT rule_key FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("*");
        assertThat(jdbc.queryForObject("SELECT action FROM mem_member_rule_audit ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("FORCE_PUSH");
    }

    // ===================== 审计分页 =====================

    @Test
    @DisplayName("审计分页：按租户隔离、倒序分页、页大小上限 100")
    void auditPageAndTenantIsolation() {
        ruleService.setRules(chainAdmin(), setReq("TENANT", null, item("MEMBER.DISCOUNT", "0.94")));
        ruleService.setRules(chainAdmin(), setReq("TENANT", null, item("MEMBER.DISCOUNT", "0.93")));
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_A1, item("GROWTH.PER_YUAN", "2")));

        // 租户 2 自己的规则与审计
        insertRule(2L, "TENANT", 2L, "MEMBER.DISCOUNT", "0.99");
        effectiveService.invalidateTenant(2L);
        ruleService.setRules(ctx(2L, "ALL", 9L, null), setReq("TENANT", null, item("MEMBER.DISCOUNT", "0.98")));

        PageResult<MemMemberRuleAudit> page1 = ruleService.auditPage(chainAdmin(), 1, 2);
        assertThat(page1.getTotal()).isEqualTo(3);
        assertThat(page1.getList()).hasSize(2);
        assertThat(page1.getList().get(0).getRuleKey()).isEqualTo("GROWTH.PER_YUAN");
        assertThat(page1.getList().get(1).getNewValue()).isEqualTo("0.93");

        PageResult<MemMemberRuleAudit> page2 = ruleService.auditPage(chainAdmin(), 2, 2);
        assertThat(page2.getList()).hasSize(1);
        assertThat(page2.getList().get(0).getNewValue()).isEqualTo("0.94");

        PageResult<MemMemberRuleAudit> tenant2 = ruleService.auditPage(ctx(2L, "ALL", 9L, null), 1, 20);
        assertThat(tenant2.getTotal()).isEqualTo(1);
        assertThat(tenant2.getList().get(0).getScopeId()).isEqualTo(2L);
        assertThat(tenant2.getList().get(0).getOperatorId()).isEqualTo(9L);

        // 非法分页参数被纠正：pageNum<=0 → 1，pageSize>100 截到 100
        PageResult<MemMemberRuleAudit> big = ruleService.auditPage(chainAdmin(), 0, 9999);
        assertThat(big.getTotal()).isEqualTo(3);
        assertThat(big.getList()).hasSize(3);
    }

    @Test
    @DisplayName("规则审计按数据范围收敛（门店仅本店 STORE；品牌本品牌+下门店+租户；链主全量；越界不见）")
    void auditPageScopedByDataScope() {
        ruleService.setRules(chainAdmin(), setReq("TENANT", null, item("SIGN_IN.POINTS", "6")));
        ruleService.setRules(chainAdmin(), setReq("BRAND", BRAND_A, item("MEMBER.DISCOUNT", "0.86")));
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_A1, item("GROWTH.PER_YUAN", "3")));
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_A2, item("GROWTH.PER_YUAN", "4")));
        ruleService.setRules(chainAdmin(), setReq("STORE", STORE_B1, item("GROWTH.PER_YUAN", "5")));
        // 租户 2 的审计不应出现在租户 1 任何范围
        insertRule(2L, "TENANT", 2L, "MEMBER.DISCOUNT", "0.99");
        effectiveService.invalidateTenant(2L);
        ruleService.setRules(ctx(2L, "ALL", 9L, null), setReq("TENANT", null, item("MEMBER.DISCOUNT", "0.98")));

        // 门店 101：仅 STORE/101
        PageResult<MemMemberRuleAudit> s101 = ruleService.auditPage(ctx(TENANT, "STORE", 5L, null, STORE_A1), 1, 50);
        assertThat(s101.getTotal()).isEqualTo(1);
        assertThat(s101.getList().get(0).getScopeType()).isEqualTo("STORE");
        assertThat(s101.getList().get(0).getScopeId()).isEqualTo(STORE_A1);

        // 门店 102：仅 STORE/102
        PageResult<MemMemberRuleAudit> s102 = ruleService.auditPage(ctx(TENANT, "STORE", 6L, null, STORE_A2), 1, 50);
        assertThat(s102.getTotal()).isEqualTo(1);
        assertThat(s102.getList().get(0).getScopeId()).isEqualTo(STORE_A2);

        // 空门店范围 / 未知范围：空页
        assertThat(ruleService.auditPage(ctx(TENANT, "STORE", 7L, null), 1, 50).getTotal()).isZero();
        assertThat(ruleService.auditPage(ctx(TENANT, null, 8L, null), 1, 50).getTotal()).isZero();

        // 品牌 11：TENANT/1 + BRAND/11 + STORE/101、STORE/102（不含 STORE/103 与租户 2）
        PageResult<MemMemberRuleAudit> brand = ruleService.auditPage(ctx(TENANT, "BRAND", 2L, BRAND_A), 1, 50);
        assertThat(brand.getTotal()).isEqualTo(4);
        assertThat(brand.getList()).extracting(MemMemberRuleAudit::getScopeType)
                .containsExactlyInAnyOrder("TENANT", "BRAND", "STORE", "STORE");
        assertThat(brand.getList().stream().filter(a -> "STORE".equals(a.getScopeType()))
                .map(MemMemberRuleAudit::getScopeId)).containsExactlyInAnyOrder(STORE_A1, STORE_A2);

        // 链主 ALL：租户 1 全量 5 条，不含租户 2
        PageResult<MemMemberRuleAudit> all = ruleService.auditPage(chainAdmin(), 1, 50);
        assertThat(all.getTotal()).isEqualTo(5);
        assertThat(all.getList()).allMatch(a -> TENANT.equals(a.getTenantId()));
    }
}
