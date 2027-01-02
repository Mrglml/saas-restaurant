package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CouponDtos;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * 券全链路集成测试（CI 临时 MySQL 实例 + Flyway + MyBatis-Plus，Mock 会员 Feign）：
 * 券模板创建/启停、发券幂等与限领/配额/时间窗、批量与券包发放、锁券→核销/释放状态机、转赠、过期任务、可用性与抵扣计算、分页范围。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class CouponServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Long TENANT = 1L;
    private static final String FIXED_RULE = "{\"couponType\":\"FIXED\",\"thresholdAmount\":50.00,\"discountAmount\":10.00,"
            + "\"discountRate\":1.00,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":30,\"perMemberLimit\":2}";

    @Autowired
    private CouponService couponService;
    @Autowired
    private com.restaurant.saas.marketing.internal.MarketingInternalController internalController;
    @Autowired
    private ActivityService activityService;
    @Autowired
    private MarketingCache cache;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private MemberFeignClient memberFeignClient;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM mkt_points_exchange");
        jdbc.update("DELETE FROM mkt_reward_record");
        jdbc.update("DELETE FROM mkt_coupon_transfer_log");
        jdbc.update("DELETE FROM mkt_coupon_grant_log");
        jdbc.update("DELETE FROM mkt_coupon_instance");
        jdbc.update("DELETE FROM mkt_activity_join");
        jdbc.update("DELETE FROM mkt_activity_sku");
        jdbc.update("DELETE FROM mkt_activity_item");
        jdbc.update("DELETE FROM mkt_activity");
        cache.evictTenant(1L);
        cache.evictTenant(2L);
    }

    private UserContext ctx(Long tenantId) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(9001L);
        c.setDataScope("ALL");
        return c;
    }

    private JsonNode json(String s) {
        try {
            return MAPPER.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private CouponDtos.CouponTemplateReq templateReq(String name, String ruleJson, Integer quotaTotal) {
        CouponDtos.CouponTemplateReq r = new CouponDtos.CouponTemplateReq();
        r.setName(name);
        r.setRuleJson(json(ruleJson));
        r.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        r.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        r.setQuotaTotal(quotaTotal);
        return r;
    }

    private Long enabledTemplate(String name, String ruleJson, int quotaTotal) {
        ActivityDtos.ActivityVO vo = couponService.createTemplate(ctx(TENANT), templateReq(name, ruleJson, quotaTotal));
        couponService.updateTemplateStatus(ctx(TENANT), vo.getId(), "ENABLED");
        return vo.getId();
    }

    private Long enabledFixedTemplate(int perMemberLimit, int quotaTotal) {
        String rule = "{\"couponType\":\"FIXED\",\"thresholdAmount\":50.00,\"discountAmount\":10.00,"
                + "\"discountRate\":1.00,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":30,\"perMemberLimit\":" + perMemberLimit + "}";
        return enabledTemplate("满50减10券", rule, quotaTotal);
    }

    private int instanceCount() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance", Integer.class);
        return c == null ? 0 : c;
    }

    private int quotaUsed(Long activityId) {
        Integer c = jdbc.queryForObject("SELECT quota_used FROM mkt_activity WHERE id = ?", Integer.class, activityId);
        return c == null ? 0 : c;
    }

    private void insertInstance(Long tenantId, Long activityId, String code, Long memberId,
                                String status, LocalDateTime validFrom, LocalDateTime validTo,
                                String lockedOrderNo, LocalDateTime lockedUntil, Integer transferCount) {
        jdbc.update("INSERT INTO mkt_coupon_instance (tenant_id, activity_id, code, member_id, name, coupon_type, "
                        + "threshold_amount, discount_amount, discount_rate, scope_type, scope_id, valid_from, valid_to, "
                        + "status, locked_order_no, locked_until, grant_type, transfer_count) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                tenantId, activityId, code, memberId, "测试券", "FIXED",
                new BigDecimal("50.00"), new BigDecimal("10.00"), new BigDecimal("1.00"), "TENANT", tenantId,
                validFrom, validTo, status, lockedOrderNo, lockedUntil, "MANUAL",
                transferCount == null ? 0 : transferCount);
    }

    private MarketingApiDtos.CouponOpReq op(Long tenantId, Long instanceId, String orderNo, Long memberId, Integer ttl) {
        MarketingApiDtos.CouponOpReq r = new MarketingApiDtos.CouponOpReq();
        r.setTenantId(tenantId);
        r.setInstanceId(instanceId);
        r.setOrderNo(orderNo);
        r.setMemberId(memberId);
        r.setTtlSeconds(ttl);
        return r;
    }

    private MktCouponInstance inst(Long tenantId, Long id) {
        return couponService.findInstance(tenantId, id);
    }

    // ===================== 模板 =====================

    @Test
    @DisplayName("券模板：创建默认 TENANT/DRAFT、非法规则 40001、启停状态流转、非 COUPON 类型拒绝编辑")
    void templateLifecycleAndValidation() {
        BizException nullReq = catchThrowableOfType(() -> couponService.createTemplate(ctx(TENANT), null), BizException.class);
        assertThat(nullReq.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        CouponDtos.CouponTemplateReq badRule = templateReq("坏券", "{\"couponType\":\"FIXED\",\"thresholdAmount\":50,\"discountAmount\":80,\"validDays\":30}", 10);
        BizException bad = catchThrowableOfType(
                () -> couponService.createTemplate(ctx(TENANT), badRule), BizException.class);
        assertThat(bad.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(bad.getMessage()).contains("discountAmount");

        ActivityDtos.ActivityVO created = couponService.createTemplate(ctx(TENANT), templateReq("满50减10券", FIXED_RULE, 100));
        assertThat(created.getActivityType()).isEqualTo("COUPON");
        assertThat(created.getScopeType()).isEqualTo("TENANT");
        assertThat(created.getScopeId()).isEqualTo(TENANT);
        assertThat(created.getStatus()).isEqualTo("DRAFT");

        ActivityDtos.ActivityVO enabled = couponService.updateTemplateStatus(ctx(TENANT), created.getId(), "ENABLED");
        assertThat(enabled.getStatus()).isEqualTo("ENABLED");
        ActivityDtos.ActivityVO disabled = couponService.updateTemplateStatus(ctx(TENANT), created.getId(), "DISABLED");
        assertThat(disabled.getStatus()).isEqualTo("DISABLED");

        CouponDtos.CouponTemplateReq update = templateReq("满50减10券(改)", "{\"couponType\":\"NO_THRESHOLD\",\"thresholdAmount\":0.00,\"discountAmount\":5.00,\"discountRate\":1.00,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":7,\"perMemberLimit\":1}", 200);
        ActivityDtos.ActivityVO updated = couponService.updateTemplate(ctx(TENANT), created.getId(), update);
        assertThat(updated.getName()).isEqualTo("满50减10券(改)");
        assertThat(updated.getQuotaTotal()).isEqualTo(200);

        // 非 COUPON 活动不可经券模板接口编辑/改状态
        ActivityDtos.ActivityReq other = new ActivityDtos.ActivityReq();
        other.setName("满60减10");
        other.setActivityType("ORDER_FULL_REDUCE");
        other.setRuleJson(json("{\"thresholdAmount\":60,\"reduceAmount\":10}"));
        other.setStartTime(LocalDateTime.now().minusHours(1));
        other.setEndTime(LocalDateTime.now().plusDays(5));
        ActivityDtos.ActivityVO otherVo = activityService.create(ctx(TENANT), other, null);
        BizException e1 = catchThrowableOfType(
                () -> couponService.updateTemplateStatus(ctx(TENANT), otherVo.getId(), "ENABLED"), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e1.getMessage()).contains("COUPON 活动不存在");

        // 跨租户编辑按不存在处理
        BizException e2 = catchThrowableOfType(
                () -> couponService.updateTemplateStatus(ctx(2L), created.getId(), "ENABLED"), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        PageResult<ActivityDtos.ActivityVO> page = couponService.pageTemplates(ctx(TENANT), 1, 10, "券", null);
        assertThat(page.getTotal()).isEqualTo(1);
        assertThat(page.getList().get(0).getName()).isEqualTo("满50减10券(改)");
    }

    // ===================== 发券 =====================

    @Test
    @DisplayName("发券成功：实例 UNUSED 全字段 + 发券日志 + 配额占用 1")
    void grantWritesInstanceGrantLogAndQuota() {
        Long tplId = enabledTemplate("满50减10券", FIXED_RULE, 5);
        LocalDateTime before = LocalDateTime.now().minusSeconds(2);

        MarketingApiDtos.GrantResp resp = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "BIZ-1", 9001L, 1);

        assertThat(resp.getSkipped()).isFalse();
        assertThat(resp.getInstanceId()).isNotNull();
        assertThat(resp.getCode()).startsWith("CP").hasSize(23);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM mkt_coupon_instance WHERE id = ?", resp.getInstanceId());
        assertThat(row.get("TENANT_ID")).isEqualTo(TENANT);
        assertThat(row.get("ACTIVITY_ID")).isEqualTo(tplId);
        assertThat(row.get("CODE")).isEqualTo(resp.getCode());
        assertThat(row.get("MEMBER_ID")).isEqualTo(2001L);
        assertThat(row.get("NAME")).isEqualTo("满50减10券");
        assertThat(row.get("COUPON_TYPE")).isEqualTo("FIXED");
        assertThat(row.get("SCOPE_TYPE")).isEqualTo("TENANT");
        assertThat(row.get("SCOPE_ID")).isEqualTo(TENANT);
        assertThat(row.get("STATUS")).isEqualTo("UNUSED");
        assertThat(row.get("GRANTED_BY")).isEqualTo(9001L);
        assertThat(row.get("GRANT_TYPE")).isEqualTo("MANUAL");
        assertThat(((Number) row.get("TRANSFER_COUNT")).intValue()).isZero();
        assertThat(row.get("LOCKED_ORDER_NO")).isNull();
        assertThat(row.get("USED_ORDER_NO")).isNull();
        assertThat(row.get("VALID_FROM")).isNotNull();
        assertThat(row.get("VALID_TO")).isNotNull();

        Map<String, Object> log = jdbc.queryForMap("SELECT * FROM mkt_coupon_grant_log WHERE instance_id = ?", resp.getInstanceId());
        assertThat(log.get("TENANT_ID")).isEqualTo(TENANT);
        assertThat(log.get("ACTIVITY_ID")).isEqualTo(tplId);
        assertThat(log.get("MEMBER_ID")).isEqualTo(2001L);
        assertThat(log.get("GRANT_TYPE")).isEqualTo("MANUAL");
        assertThat(log.get("BIZ_NO")).isEqualTo("BIZ-1");
        assertThat(log.get("OPERATOR_ID")).isEqualTo(9001L);

        assertThat(quotaUsed(tplId)).isEqualTo(1);
        LocalDateTime validFrom = ((java.sql.Timestamp) row.get("VALID_FROM")).toLocalDateTime();
        LocalDateTime validTo = ((java.sql.Timestamp) row.get("VALID_TO")).toLocalDateTime();
        assertThat(validFrom).isAfterOrEqualTo(before);
        assertThat(validTo).isAfter(validFrom.plusDays(29)).isBefore(validFrom.plusDays(31));
    }

    @Test
    @DisplayName("发券幂等：同一 bizNo 重放返回 skipped 与原券码，不新增实例/日志/配额")
    void grantIsIdempotentByBizNo() {
        Long tplId = enabledTemplate("满50减10券", FIXED_RULE, 5);

        MarketingApiDtos.GrantResp first = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "BIZ-1", 9001L, 1);
        MarketingApiDtos.GrantResp second = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "BIZ-1", 9001L, 1);

        assertThat(second.getSkipped()).isTrue();
        assertThat(second.getInstanceId()).isEqualTo(first.getInstanceId());
        assertThat(second.getCode()).isEqualTo(first.getCode());
        assertThat(second.getReason()).isEqualTo("已发放（幂等跳过）");
        assertThat(instanceCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_grant_log", Integer.class)).isEqualTo(1);
        assertThat(quotaUsed(tplId)).isEqualTo(1);
    }

    @Test
    @DisplayName("发券校验：必填参数 40001、模板未启用/不在时间窗 40908、配额耗尽 40905")
    void grantValidationAndGuards() {
        BizException e1 = catchThrowableOfType(
                () -> couponService.grantOne(null, 1L, 2001L, "MANUAL", "B", 0L, 1), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).isEqualTo("tenantId/activityId/memberId/bizNo 必填");
        BizException e2 = catchThrowableOfType(
                () -> couponService.grantOne(TENANT, 1L, 2001L, "MANUAL", " ", 0L, 1), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // DRAFT（未启用）
        ActivityDtos.ActivityVO draft = couponService.createTemplate(ctx(TENANT), templateReq("未启用券", FIXED_RULE, 10));
        BizException disabled = catchThrowableOfType(
                () -> couponService.grantOne(TENANT, draft.getId(), 2001L, "MANUAL", "B-1", 0L, 1), BizException.class);
        assertThat(disabled.getCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());
        assertThat(disabled.getMessage()).contains("券模板未启用");

        // 启用但尚未到发放开始时间
        CouponDtos.CouponTemplateReq future = templateReq("未来券", FIXED_RULE, 10);
        future.setStartTime(LocalDateTime.now().plusDays(1).withNano(0));
        future.setEndTime(LocalDateTime.now().plusDays(10).withNano(0));
        ActivityDtos.ActivityVO futureVo = couponService.createTemplate(ctx(TENANT), future);
        couponService.updateTemplateStatus(ctx(TENANT), futureVo.getId(), "ENABLED");
        BizException notYet = catchThrowableOfType(
                () -> couponService.grantOne(TENANT, futureVo.getId(), 2001L, "MANUAL", "B-2", 0L, 1), BizException.class);
        assertThat(notYet.getCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());
        assertThat(notYet.getMessage()).contains("券模板不在发放时间窗内");

        // 配额 1 张：第二人发完
        Long quotaTpl = enabledTemplate("限量1张券", FIXED_RULE, 1);
        MarketingApiDtos.GrantResp ok = couponService.grantOne(TENANT, quotaTpl, 2001L, "MANUAL", "Q-1", 0L, 1);
        assertThat(ok.getSkipped()).isFalse();
        BizException exhausted = catchThrowableOfType(
                () -> couponService.grantOne(TENANT, quotaTpl, 2002L, "MANUAL", "Q-2", 0L, 1), BizException.class);
        assertThat(exhausted.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(exhausted.getMessage()).isEqualTo("券已发完");
        assertThat(quotaUsed(quotaTpl)).isEqualTo(1);
        // 未启用/未到时间/发完 均未多落实例
        assertThat(instanceCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("每人限领：第 3 张报 40911，其他会员不受影响")
    void grantEnforcesPerMemberLimit() {
        Long tplId = enabledFixedTemplate(2, 10);

        MarketingApiDtos.GrantResp g1 = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "M-1", 0L, 1);
        MarketingApiDtos.GrantResp g2 = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "M-2", 0L, 1);
        assertThat(g1.getSkipped()).isFalse();
        assertThat(g2.getSkipped()).isFalse();

        BizException limit = catchThrowableOfType(
                () -> couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "M-3", 0L, 1), BizException.class);
        assertThat(limit.getCode()).isEqualTo(ErrorCode.COUPON_LIMIT_EXCEEDED.getCode());
        assertThat(limit.getMessage()).isEqualTo("超过每人限领 2 张");

        MarketingApiDtos.GrantResp other = couponService.grantOne(TENANT, tplId, 2002L, "MANUAL", "M-4", 0L, 1);
        assertThat(other.getSkipped()).isFalse();
        assertThat(instanceCount()).isEqualTo(3);
        assertThat(quotaUsed(tplId)).isEqualTo(3);
    }

    @Test
    @DisplayName("有效期规则：FIXED 按 fixedFrom/fixedTo；PERCENT 写入折扣率与零门槛")
    void grantValidityModes() {
        String fixedRule = "{\"couponType\":\"FIXED\",\"thresholdAmount\":50.00,\"discountAmount\":10.00,\"discountRate\":1.00,"
                + "\"validType\":\"FIXED\",\"fixedFrom\":\"2026-12-01 00:00:00\",\"fixedTo\":\"2027-12-31 23:59:59\",\"perMemberLimit\":1}";
        Long fixedTpl = enabledTemplate("固定有效期券", fixedRule, 10);
        MarketingApiDtos.GrantResp r1 = couponService.grantOne(TENANT, fixedTpl, 2001L, "MANUAL", "F-1", 0L, 1);
        Map<String, Object> row1 = jdbc.queryForMap("SELECT * FROM mkt_coupon_instance WHERE id = ?", r1.getInstanceId());
        assertThat(((java.sql.Timestamp) row1.get("VALID_FROM")).toLocalDateTime())
                .isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0, 0));
        assertThat(((java.sql.Timestamp) row1.get("VALID_TO")).toLocalDateTime())
                .isEqualTo(LocalDateTime.of(2027, 12, 31, 23, 59, 59));

        String percentRule = "{\"couponType\":\"PERCENT\",\"thresholdAmount\":0.00,\"discountAmount\":0.00,\"discountRate\":0.80,"
                + "\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":7,\"perMemberLimit\":1}";
        Long percentTpl = enabledTemplate("酸梅汤8折券", percentRule, 10);
        MarketingApiDtos.GrantResp r2 = couponService.grantOne(TENANT, percentTpl, 2001L, "MANUAL", "P-1", 0L, 1);
        Map<String, Object> row2 = jdbc.queryForMap("SELECT * FROM mkt_coupon_instance WHERE id = ?", r2.getInstanceId());
        assertThat(row2.get("COUPON_TYPE")).isEqualTo("PERCENT");
        assertThat((BigDecimal) row2.get("DISCOUNT_RATE")).isEqualByComparingTo("0.80");
        assertThat((BigDecimal) row2.get("THRESHOLD_AMOUNT")).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("批量发券：逐个成功/幂等跳过/失败原因汇总，参数与 all 兜底（会员服务异常 50301）")
    void grantBatchReportsPerMemberResult() {
        BizException e1 = catchThrowableOfType(
                () -> couponService.grantBatch(ctx(TENANT), new CouponDtos.GrantRequest()), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).isEqualTo("templateId 必填");

        Long tplId = enabledFixedTemplate(1, 10);
        for (long id : new long[]{2001L, 2002L, 2003L, 3001L, 3002L}) {
            MemberApiDtos.MemberBrief mb = new MemberApiDtos.MemberBrief();
            mb.setId(id);
            mb.setStatus(1);
            when(memberFeignClient.getMember(id, TENANT)).thenReturn(mb);
        }
        CouponDtos.GrantRequest req = new CouponDtos.GrantRequest();
        req.setTemplateId(tplId);
        req.setMemberIds(Arrays.asList(2001L, 2002L));
        req.setBizNo("BATCH-1");

        CouponDtos.GrantBatchVO first = couponService.grantBatch(ctx(TENANT), req);
        assertThat(first.getSuccessIds()).containsExactly(2001L, 2002L);
        assertThat(first.getSkippedIds()).isEmpty();
        assertThat(first.getFailed()).isEmpty();

        CouponDtos.GrantBatchVO replay = couponService.grantBatch(ctx(TENANT), req);
        assertThat(replay.getSuccessIds()).isEmpty();
        assertThat(replay.getSkippedIds()).containsExactly(2001L, 2002L);

        CouponDtos.GrantRequest limited = new CouponDtos.GrantRequest();
        limited.setTemplateId(tplId);
        limited.setMemberIds(Arrays.asList(2001L, 2003L));
        limited.setBizNo("BATCH-2");
        CouponDtos.GrantBatchVO second = couponService.grantBatch(ctx(TENANT), limited);
        assertThat(second.getSuccessIds()).containsExactly(2003L);
        assertThat(second.getFailed()).hasSize(1);
        assertThat(second.getFailed().get(0).getId()).isEqualTo(2001L);
        assertThat(second.getFailed().get(0).getReason()).isEqualTo("超过每人限领 1 张");

        CouponDtos.GrantRequest missing = new CouponDtos.GrantRequest();
        missing.setTemplateId(tplId);
        BizException noMembers = catchThrowableOfType(
                () -> couponService.grantBatch(ctx(TENANT), missing), BizException.class);
        assertThat(noMembers.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(noMembers.getMessage()).isEqualTo("memberIds 与 all 至少提供一项");

        when(memberFeignClient.allMemberIds(TENANT, 1000)).thenReturn(Arrays.asList(3001L, 3002L));
        CouponDtos.GrantRequest allReq = new CouponDtos.GrantRequest();
        allReq.setTemplateId(tplId);
        allReq.setAll(true);
        allReq.setBizNo("BATCH-ALL");
        CouponDtos.GrantBatchVO allVo = couponService.grantBatch(ctx(TENANT), allReq);
        assertThat(allVo.getSuccessIds()).containsExactly(3001L, 3002L);

        doThrow(new RuntimeException("member down")).when(memberFeignClient).allMemberIds(TENANT, 1000);
        CouponDtos.GrantRequest downReq = new CouponDtos.GrantRequest();
        downReq.setTemplateId(tplId);
        downReq.setAll(true);
        downReq.setBizNo("BATCH-DOWN");
        BizException down = catchThrowableOfType(
                () -> couponService.grantBatch(ctx(TENANT), downReq), BizException.class);
        assertThat(down.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
    }

    @Test
    @DisplayName("按数量发券：qty=2 生成 #1/#2 两条日志且重放幂等跳过")
    void grantQtyAppendsIndexAndIsIdempotent() {
        Long tplId = enabledFixedTemplate(5, 10);

        java.util.List<MarketingApiDtos.GrantResp> first = couponService.grantQty(TENANT, tplId, 2001L, "REWARD", "RK-1", 0L, 2);
        assertThat(first).hasSize(2);
        assertThat(first.get(0).getSkipped()).isFalse();
        assertThat(first.get(1).getSkipped()).isFalse();
        assertThat(first.get(0).getCode()).isNotEqualTo(first.get(1).getCode());
        assertThat(jdbc.queryForList("SELECT biz_no FROM mkt_coupon_grant_log ORDER BY id", String.class))
                .containsExactly("RK-1#1", "RK-1#2");
        assertThat(quotaUsed(tplId)).isEqualTo(2);

        java.util.List<MarketingApiDtos.GrantResp> replay = couponService.grantQty(TENANT, tplId, 2001L, "REWARD", "RK-1", 0L, 2);
        assertThat(replay).hasSize(2);
        assertThat(replay.get(0).getSkipped()).isTrue();
        assertThat(replay.get(1).getSkipped()).isTrue();
        assertThat(replay.get(0).getInstanceId()).isEqualTo(first.get(0).getInstanceId());
        assertThat(instanceCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("券包发放：包内每个券模板按 qty 各发若干张，同 bizNo 重放全跳过；未启用/类型不符拒绝")
    void grantPackIssuesEachCouponAndIsIdempotent() {
        Long tplA = enabledFixedTemplate(5, 10);
        Long tplB = enabledTemplate("无门槛5元券", "{\"couponType\":\"NO_THRESHOLD\",\"thresholdAmount\":0.00,\"discountAmount\":5.00,\"discountRate\":1.00,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":7,\"perMemberLimit\":5}", 10);

        ActivityDtos.ItemReq itemA = new ActivityDtos.ItemReq();
        itemA.setItemType("COUPON");
        itemA.setItemId(tplA);
        itemA.setQty(1);
        ActivityDtos.ItemReq itemB = new ActivityDtos.ItemReq();
        itemB.setItemType("COUPON");
        itemB.setItemId(tplB);
        itemB.setQty(2);

        ActivityDtos.ActivityReq pack = new ActivityDtos.ActivityReq();
        pack.setName("新人券包");
        pack.setActivityType("COUPON_PACK");
        pack.setRuleJson(json("{\"perMemberLimit\":10}"));
        pack.setStartTime(LocalDateTime.now().minusHours(1));
        pack.setEndTime(LocalDateTime.now().plusDays(10));
        pack.setItems(Arrays.asList(itemA, itemB));
        ActivityDtos.ActivityVO packVo = activityService.create(ctx(TENANT), pack, null);
        assertThat(packVo.getItems()).hasSize(2);

        // 未启用不可发
        BizException draft = catchThrowableOfType(
                () -> couponService.grantPack(TENANT, packVo.getId(), 2001L, "PACK-0", 9001L), BizException.class);
        assertThat(draft.getCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());
        assertThat(draft.getMessage()).isEqualTo("券包未启用");

        // 不是券包活动
        BizException notPack = catchThrowableOfType(
                () -> couponService.grantPack(TENANT, tplA, 2001L, "PACK-X", 9001L), BizException.class);
        assertThat(notPack.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(notPack.getMessage()).contains("不是券包活动");

        activityService.updateStatus(ctx(TENANT), packVo.getId(), "ENABLED");
        MemberApiDtos.MemberBrief member2001 = new MemberApiDtos.MemberBrief();
        member2001.setId(2001L);
        member2001.setStatus(1);
        when(memberFeignClient.getMember(2001L, TENANT)).thenReturn(member2001);
        java.util.List<MarketingApiDtos.GrantResp> issued = couponService.grantPack(TENANT, packVo.getId(), 2001L, "PACK-1", 9001L);
        assertThat(issued).hasSize(3);
        assertThat(issued).allMatch(r -> Boolean.FALSE.equals(r.getSkipped()));
        assertThat(issued.stream().map(MarketingApiDtos.GrantResp::getCode).distinct().count()).isEqualTo(3);
        assertThat(instanceCount()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance WHERE member_id = 2001 AND grant_type = 'PACK'",
                Integer.class)).isEqualTo(3);

        java.util.List<MarketingApiDtos.GrantResp> replay = couponService.grantPack(TENANT, packVo.getId(), 2001L, "PACK-1", 9001L);
        assertThat(replay).hasSize(3);
        assertThat(replay).allMatch(r -> Boolean.TRUE.equals(r.getSkipped()));
        assertThat(instanceCount()).isEqualTo(3);
    }

    // ===================== 状态机 =====================

    @Test
    @DisplayName("锁券与释放：UNUSED→LOCKED（幂等同单）→UNUSED；重复占用/跨会员/锁定单不匹配被拒")
    void lockAndReleaseStateMachine() {
        Long tplId = enabledFixedTemplate(5, 10);
        Long instId = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "S-1", 0L, 1).getInstanceId();

        MarketingApiDtos.CouponOpResp locked = couponService.lock(op(TENANT, instId, "O-1", 2001L, 600));
        assertThat(locked.getStatus()).isEqualTo("LOCKED");
        assertThat(locked.getInstanceId()).isEqualTo(instId);
        assertThat(locked.getLockedOrderNo()).isEqualTo("O-1");
        MktCouponInstance lockedInst = inst(TENANT, instId);
        assertThat(lockedInst.getStatus()).isEqualTo("LOCKED");
        assertThat(lockedInst.getLockedOrderNo()).isEqualTo("O-1");
        assertThat(lockedInst.getLockedUntil()).isAfter(LocalDateTime.now().plusMinutes(5));

        // 同订单重复锁定幂等
        MarketingApiDtos.CouponOpResp again = couponService.lock(op(TENANT, instId, "O-1", 2001L, 600));
        assertThat(again.getStatus()).isEqualTo("LOCKED");
        assertThat(again.getLockedOrderNo()).isEqualTo("O-1");

        // 已锁定被其他订单占用
        BizException occupied = catchThrowableOfType(
                () -> couponService.lock(op(TENANT, instId, "O-2", 2001L, 600)), BizException.class);
        assertThat(occupied.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(occupied.getMessage()).isEqualTo("券状态不可用: LOCKED");

        // 其他会员不可用该券
        Long inst2 = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "S-2", 0L, 1).getInstanceId();
        BizException notMine = catchThrowableOfType(
                () -> couponService.lock(op(TENANT, inst2, "O-9", 9999L, 600)), BizException.class);
        assertThat(notMine.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(notMine.getMessage()).isEqualTo("券不属于当前会员");

        // 锁定单号不匹配不可释放
        BizException wrongOrder = catchThrowableOfType(
                () -> couponService.release(op(TENANT, instId, "O-OTHER", 2001L, null)), BizException.class);
        assertThat(wrongOrder.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(wrongOrder.getMessage()).isEqualTo("券锁定单号不匹配，无法释放");
        assertThat(inst(TENANT, instId).getStatus()).isEqualTo("LOCKED");

        MarketingApiDtos.CouponOpResp released = couponService.release(op(TENANT, instId, "O-1", 2001L, null));
        assertThat(released.getStatus()).isEqualTo("UNUSED");
        assertThat(released.getLockedOrderNo()).isNull();
        assertThat(inst(TENANT, instId).getLockedUntil()).isNull();

        // 重复释放幂等
        MarketingApiDtos.CouponOpResp releaseAgain = couponService.release(op(TENANT, instId, "O-1", 2001L, null));
        assertThat(releaseAgain.getStatus()).isEqualTo("UNUSED");
    }

    @Test
    @DisplayName("核销：必须锁定到当前订单→USED 记 usedOrderNo/usedTime；重复核销幂等；已核销不可释放")
    void useTransitionsAndGuards() {
        Long tplId = enabledFixedTemplate(5, 10);
        Long instId = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "U-1", 0L, 1).getInstanceId();

        BizException notLocked = catchThrowableOfType(
                () -> couponService.use(op(TENANT, instId, "O-1", 2001L, null)), BizException.class);
        assertThat(notLocked.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(notLocked.getMessage()).isEqualTo("券未锁定到当前订单，无法核销");

        couponService.lock(op(TENANT, instId, "O-1", 2001L, 600));
        BizException wrongOrder = catchThrowableOfType(
                () -> couponService.use(op(TENANT, instId, "O-2", 2001L, null)), BizException.class);
        assertThat(wrongOrder.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());

        MarketingApiDtos.CouponOpResp used = couponService.use(op(TENANT, instId, "O-1", 2001L, null));
        assertThat(used.getStatus()).isEqualTo("USED");
        assertThat(used.getLockedOrderNo()).isNull();
        MktCouponInstance db = inst(TENANT, instId);
        assertThat(db.getStatus()).isEqualTo("USED");
        assertThat(db.getUsedOrderNo()).isEqualTo("O-1");
        assertThat(db.getUsedTime()).isNotNull();
        assertThat(db.getLockedOrderNo()).isNull();

        // 同订单重复核销幂等
        MarketingApiDtos.CouponOpResp again = couponService.use(op(TENANT, instId, "O-1", 2001L, null));
        assertThat(again.getStatus()).isEqualTo("USED");

        BizException releaseUsed = catchThrowableOfType(
                () -> couponService.release(op(TENANT, instId, "O-1", 2001L, null)), BizException.class);
        assertThat(releaseUsed.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(releaseUsed.getMessage()).isEqualTo("券已核销，无法释放");
    }

    @Test
    @DisplayName("状态机参数与边界：必填 40001、券不存在/跨租户 40401、已过有效期 40905、ttl 不越过券有效期")
    void stateMachineValidationAndBoundaries() {
        BizException nullReq = catchThrowableOfType(() -> couponService.lock(null), BizException.class);
        assertThat(nullReq.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(nullReq.getMessage()).isEqualTo("tenantId/instanceId/orderNo 必填");
        BizException blankOrder = catchThrowableOfType(
                () -> couponService.use(op(TENANT, 1L, " ", 2001L, null)), BizException.class);
        assertThat(blankOrder.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        BizException missing = catchThrowableOfType(
                () -> couponService.release(op(TENANT, 999999L, "O-1", 2001L, null)), BizException.class);
        assertThat(missing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(missing.getMessage()).isEqualTo("券不存在: 999999");

        LocalDateTime now = LocalDateTime.now().withNano(0);
        insertInstance(TENANT, 100L, "CP-EXPIRED", 2001L, "UNUSED", now.minusDays(10), now.minusDays(1), null, null, 0);
        Long expiredId = jdbc.queryForObject("SELECT id FROM mkt_coupon_instance WHERE code = 'CP-EXPIRED'", Long.class);
        BizException expired = catchThrowableOfType(
                () -> couponService.lock(op(TENANT, expiredId, "O-1", 2001L, 600)), BizException.class);
        assertThat(expired.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(expired.getMessage()).isEqualTo("券不在有效期内");
        // 跨租户按不存在处理
        BizException crossTenant = catchThrowableOfType(
                () -> couponService.lock(op(2L, expiredId, "O-1", 2001L, 600)), BizException.class);
        assertThat(crossTenant.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        // ttl 超过券有效期时 lockedUntil 被券 validTo 封顶
        LocalDateTime validTo = now.plusSeconds(60);
        insertInstance(TENANT, 100L, "CP-NEAR", 2001L, "UNUSED", now.minusDays(1), validTo, null, null, 0);
        Long nearId = jdbc.queryForObject("SELECT id FROM mkt_coupon_instance WHERE code = 'CP-NEAR'", Long.class);
        MarketingApiDtos.CouponOpResp locked = couponService.lock(op(TENANT, nearId, "O-NEAR", 2001L, 3600));
        assertThat(locked.getStatus()).isEqualTo("LOCKED");
        assertThat(inst(TENANT, nearId).getLockedUntil()).isBeforeOrEqualTo(validTo);
    }

    // ===================== 转赠 =====================

    @Test
    @DisplayName("转赠：仅本人 UNUSED、不可转自己、接收人需存在、仅限 1 次并写转赠日志")
    void transferMovesCouponOnce() {
        Long tplId = enabledFixedTemplate(5, 10);
        Long instId = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "T-1", 0L, 1).getInstanceId();
        MemberApiDtos.MemberBrief target = new MemberApiDtos.MemberBrief();
        target.setId(2002L);
        target.setName("李四");
        when(memberFeignClient.getMember(2002L, TENANT)).thenReturn(target);
        when(memberFeignClient.getMember(2003L, TENANT)).thenReturn(target);
        when(memberFeignClient.getMember(2004L, TENANT)).thenReturn(null);

        BizException toSelf = catchThrowableOfType(
                () -> couponService.transfer(ctx(TENANT), instId, 2001L), BizException.class);
        assertThat(toSelf.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(toSelf.getMessage()).isEqualTo("不能转赠给自己");

        BizException noTarget = catchThrowableOfType(
                () -> couponService.transfer(ctx(TENANT), instId, 2004L), BizException.class);
        assertThat(noTarget.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(noTarget.getMessage()).isEqualTo("接收会员不存在");

        BizException notFound = catchThrowableOfType(
                () -> couponService.transfer(ctx(TENANT), 999999L, 2002L), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(notFound.getMessage()).isEqualTo("券不存在");

        MktCouponInstance moved = couponService.transfer(ctx(TENANT), instId, 2002L);
        assertThat(moved.getMemberId()).isEqualTo(2002L);
        assertThat(moved.getTransferCount()).isEqualTo(1);
        assertThat(moved.getStatus()).isEqualTo("UNUSED");
        Map<String, Object> log = jdbc.queryForMap("SELECT * FROM mkt_coupon_transfer_log WHERE instance_id = ?", instId);
        assertThat(log.get("FROM_MEMBER_ID")).isEqualTo(2001L);
        assertThat(log.get("TO_MEMBER_ID")).isEqualTo(2002L);
        assertThat(log.get("TENANT_ID")).isEqualTo(TENANT);

        // 仅可转赠 1 次
        BizException again = catchThrowableOfType(
                () -> couponService.transfer(ctx(TENANT), instId, 2003L), BizException.class);
        assertThat(again.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(again.getMessage()).contains("券不可转赠");

        // 已锁定不可转赠
        Long inst2 = couponService.grantOne(TENANT, tplId, 2001L, "MANUAL", "T-2", 0L, 1).getInstanceId();
        couponService.lock(op(TENANT, inst2, "O-T2", 2001L, 600));
        BizException locked = catchThrowableOfType(
                () -> couponService.transfer(ctx(TENANT), inst2, 2002L), BizException.class);
        assertThat(locked.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(locked.getMessage()).isEqualTo("仅未使用的券可转赠");
    }

    // ===================== 过期任务 =====================

    @Test
    @DisplayName("过期任务：UNUSED 过期→EXPIRED；锁定超时未支付回退（有效期内 UNUSED / 已过期 EXPIRED）")
    void expireJobExpiresUnusedAndUnlocksTimedOut() {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        insertInstance(TENANT, 100L, "CP-E1", 2001L, "UNUSED", now.minusDays(10), now.minusHours(1), null, null, 0);
        insertInstance(TENANT, 100L, "CP-E2", 2001L, "LOCKED", now.minusDays(10), now.plusDays(5),
                "O-OLD", now.minusMinutes(10), 0);
        insertInstance(TENANT, 100L, "CP-E3", 2001L, "LOCKED", now.minusDays(10), now.minusHours(1),
                "O-OLD2", now.minusMinutes(10), 0);
        insertInstance(TENANT, 100L, "CP-E4", 2001L, "UNUSED", now.minusDays(1), now.plusDays(5), null, null, 0);

        couponService.expireJob();

        assertThat(statusOf("CP-E1")).isEqualTo("EXPIRED");
        assertThat(statusOf("CP-E2")).isEqualTo("UNUSED");
        assertThat(statusOf("CP-E3")).isEqualTo("EXPIRED");
        assertThat(statusOf("CP-E4")).isEqualTo("UNUSED");
        Map<String, Object> e2 = jdbc.queryForMap("SELECT locked_order_no, locked_until FROM mkt_coupon_instance WHERE code = 'CP-E2'");
        assertThat(e2.get("LOCKED_ORDER_NO")).isNull();
        assertThat(e2.get("LOCKED_UNTIL")).isNull();
    }

    private String statusOf(String code) {
        return jdbc.queryForObject("SELECT status FROM mkt_coupon_instance WHERE code = ?", String.class, code);
    }

    // ===================== 可用性与抵扣 =====================

    @Test
    @DisplayName("可用性与抵扣：租户/门店范围、状态、有效期判定；固定/折扣抵扣封顶与非法基数归零")
    void usableAndDeductCalculations() {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        MktCouponInstance tenantUnused = buildInstance("TENANT", TENANT, "UNUSED", now.minusDays(1), now.plusDays(1));
        assertThat(couponService.usableForOrder(tenantUnused, TENANT, 101L, now)).isTrue();
        assertThat(couponService.usableForOrder(tenantUnused, 2L, 101L, now)).isFalse();
        assertThat(couponService.usableForOrder(buildInstance("TENANT", TENANT, "LOCKED", now.minusDays(1), now.plusDays(1)), TENANT, 101L, now)).isFalse();
        assertThat(couponService.usableForOrder(buildInstance("TENANT", TENANT, "UNUSED", now.plusHours(1), now.plusDays(1)), TENANT, 101L, now)).isFalse();
        assertThat(couponService.usableForOrder(buildInstance("TENANT", TENANT, "UNUSED", now.minusDays(2), now.minusDays(1)), TENANT, 101L, now)).isFalse();
        assertThat(couponService.usableForOrder(buildInstance("STORE", 101L, "UNUSED", now.minusDays(1), now.plusDays(1)), TENANT, 101L, now)).isTrue();
        assertThat(couponService.usableForOrder(buildInstance("STORE", 101L, "UNUSED", now.minusDays(1), now.plusDays(1)), TENANT, 102L, now)).isFalse();
        assertThat(couponService.usableForOrder(buildInstance("STORE", 101L, "UNUSED", now.minusDays(1), now.plusDays(1)), TENANT, null, now)).isFalse();
        assertThat(couponService.usableForOrder(buildInstance("BRAND", 11L, "UNUSED", now.minusDays(1), now.plusDays(1)), TENANT, 101L, now)).isFalse();
        assertThat(couponService.usableForOrder(null, TENANT, 101L, now)).isFalse();

        BigDecimal base = new BigDecimal("50.00");
        // 固定满减：最多抵到基数
        assertThat(couponService.deductOf(fixed(null, "10.00", "1.00"), base)).isEqualTo(new BigDecimal("10.00"));
        assertThat(couponService.deductOf(fixed(null, "10.00", "1.00"), new BigDecimal("8.00"))).isEqualTo(new BigDecimal("8.00"));
        // 折扣券：按比率抵扣
        assertThat(couponService.deductOf(percent("0.80", "0.00"), base)).isEqualTo(new BigDecimal("10.00"));
        // 非法基数 / 空值 / 负值
        assertThat(couponService.deductOf(fixed(null, "10.00", "1.00"), BigDecimal.ZERO)).isEqualTo(new BigDecimal("0.00"));
        assertThat(couponService.deductOf(fixed(null, "10.00", "1.00"), new BigDecimal("-5"))).isEqualTo(new BigDecimal("0.00"));
        assertThat(couponService.deductOf(fixed(null, null, "1.00"), base)).isEqualTo(new BigDecimal("0.00"));
        assertThat(couponService.deductOf(fixed(null, "-5.00", "1.00"), base)).isEqualTo(new BigDecimal("0.00"));
        MktCouponInstance noRate = percent("0.80", "0.00");
        noRate.setDiscountRate(null);
        assertThat(couponService.deductOf(noRate, base)).isEqualTo(new BigDecimal("0.00"));
    }

    private MktCouponInstance buildInstance(String scopeType, Long scopeId, String status, LocalDateTime from, LocalDateTime to) {
        MktCouponInstance i = new MktCouponInstance();
        i.setTenantId(TENANT);
        i.setScopeType(scopeType);
        i.setScopeId(scopeId);
        i.setStatus(status);
        i.setValidFrom(from);
        i.setValidTo(to);
        return i;
    }

    private MktCouponInstance fixed(String threshold, String amount, String rate) {
        MktCouponInstance i = new MktCouponInstance();
        i.setCouponType("FIXED");
        i.setThresholdAmount(threshold == null ? null : new BigDecimal(threshold));
        i.setDiscountAmount(amount == null ? null : new BigDecimal(amount));
        i.setDiscountRate(new BigDecimal(rate));
        return i;
    }

    private MktCouponInstance percent(String rate, String amount) {
        MktCouponInstance i = new MktCouponInstance();
        i.setCouponType("PERCENT");
        i.setDiscountRate(new BigDecimal(rate));
        i.setDiscountAmount(new BigDecimal(amount));
        return i;
    }

    // ===================== 查询 =====================

    @Test
    @DisplayName("券实例分页：租户隔离 + 会员/活动/状态筛选 + 倒序")
    void pageInstancesScopedByTenantAndFilters() {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        insertInstance(TENANT, 100L, "CP-P1", 2001L, "UNUSED", now.minusDays(1), now.plusDays(5), null, null, 0);
        insertInstance(TENANT, 100L, "CP-P2", 2001L, "LOCKED", now.minusDays(1), now.plusDays(5), "O-1", now.plusMinutes(10), 0);
        insertInstance(TENANT, 100L, "CP-P3", 2002L, "UNUSED", now.minusDays(1), now.plusDays(5), null, null, 0);
        insertInstance(2L, 100L, "CP-P4", 2001L, "UNUSED", now.minusDays(1), now.plusDays(5), null, null, 0);

        PageResult<MktCouponInstance> all = couponService.pageInstances(ctx(TENANT), 1, 10, null, null, null);
        assertThat(all.getTotal()).isEqualTo(3);
        assertThat(all.getList()).extracting(MktCouponInstance::getCode).containsExactly("CP-P3", "CP-P2", "CP-P1");

        PageResult<MktCouponInstance> byMember = couponService.pageInstances(ctx(TENANT), 1, 10, 2001L, null, null);
        assertThat(byMember.getTotal()).isEqualTo(2);
        assertThat(byMember.getList()).extracting(MktCouponInstance::getCode).containsExactly("CP-P2", "CP-P1");

        assertThat(couponService.pageInstances(ctx(TENANT), 1, 10, 2001L, null, "LOCKED").getTotal()).isEqualTo(1);
        assertThat(couponService.pageInstances(ctx(TENANT), 1, 10, null, 100L, "UNUSED").getTotal()).isEqualTo(2);
        assertThat(couponService.pageInstances(ctx(TENANT), 1, 10, null, 200L, null).getTotal()).isZero();
        assertThat(couponService.pageInstances(ctx(2L), 1, 10, null, null, null).getTotal()).isEqualTo(1);

        // 分页参数纠正：pageNum<1、size 超上限
        PageResult<MktCouponInstance> firstPage = couponService.pageInstances(ctx(TENANT), 0, 2, null, null, null);
        assertThat(firstPage.getList()).hasSize(2);
    }

    @Test
    @DisplayName("status=USABLE 语义为 UNUSED 且在有效期内；内部查券 usable 计数与之一致")
    void usableStatusSemantics() {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        insertInstance(TENANT, 100L, "CP-U1", 2001L, "UNUSED", now.minusHours(1), now.plusDays(3), null, null, 0);
        insertInstance(TENANT, 100L, "CP-U2", 2001L, "UNUSED", now.minusDays(5), now.minusHours(1), null, null, 0);
        insertInstance(TENANT, 100L, "CP-U3", 2001L, "LOCKED", now.minusHours(1), now.plusDays(3), "O-1", now.plusHours(1), 0);
        insertInstance(TENANT, 100L, "CP-U4", 2001L, "USED", now.minusDays(2), now.plusDays(3), null, null, 0);

        PageResult<MktCouponInstance> usable = couponService.pageInstancesByTenant(TENANT, 1, 10, 2001L, null, "USABLE");
        assertThat(usable.getTotal()).isEqualTo(1);
        assertThat(usable.getList()).extracting(MktCouponInstance::getCode).containsExactly("CP-U1");

        MarketingApiDtos.MemberCouponsResp r = internalController.memberCoupons(2001L, TENANT, "USABLE", 10);
        assertThat(r.getTotal()).isEqualTo(1);
        assertThat(r.getUsable()).isEqualTo(1);
        assertThat(r.getCoupons()).hasSize(1);
        assertThat(r.getCoupons().get(0).getStatus()).isEqualTo("UNUSED");

        MarketingApiDtos.MemberCouponsResp all = internalController.memberCoupons(2001L, TENANT, null, 10);
        assertThat(all.getTotal()).isEqualTo(4);
        assertThat(all.getUsable()).isEqualTo(1);
    }

    @Test
    @DisplayName("memberUnusedCoupons 仅返回本会员有效期内 UNUSED 券")
    void memberUnusedCouponsFilters() {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        insertInstance(TENANT, 100L, "CP-M1", 2001L, "UNUSED", now.minusDays(1), now.plusDays(1), null, null, 0);
        insertInstance(TENANT, 100L, "CP-M2", 2001L, "LOCKED", now.minusDays(1), now.plusDays(1), "O-1", now.plusMinutes(5), 0);
        insertInstance(TENANT, 100L, "CP-M3", 2001L, "UNUSED", now.plusHours(1), now.plusDays(1), null, null, 0);
        insertInstance(TENANT, 100L, "CP-M4", 2002L, "UNUSED", now.minusDays(1), now.plusDays(1), null, null, 0);

        java.util.List<MktCouponInstance> list = couponService.memberUnusedCoupons(TENANT, 2001L, now);
        assertThat(list).extracting(MktCouponInstance::getCode).containsExactly("CP-M1");
    }

    @Test
    @DisplayName("findInstance 租户不匹配或 id 为空返回 null")
    void findInstanceTenantScoped() {
        assertThat(couponService.findInstance(TENANT, null)).isNull();
        assertThat(couponService.findInstance(TENANT, 999999L)).isNull();
        LocalDateTime now = LocalDateTime.now().withNano(0);
        insertInstance(2L, 100L, "CP-X", 2001L, "UNUSED", now.minusDays(1), now.plusDays(1), null, null, 0);
        Long id = jdbc.queryForObject("SELECT id FROM mkt_coupon_instance WHERE code = 'CP-X'", Long.class);
        assertThat(couponService.findInstance(TENANT, id)).isNull();
        assertThat(couponService.findInstance(2L, id)).isNotNull();
    }

    @Test
    @DisplayName("批量发券校验会员存在/启用——不存在或停用记 failed 不落券实例；正常会员不受影响")
    void grantBatchRejectsMissingOrDisabledMember() {
        Long tplId = enabledFixedTemplate(5, 10);
        MemberApiDtos.MemberBrief ok = new MemberApiDtos.MemberBrief();
        ok.setId(2001L);
        ok.setStatus(1);
        when(memberFeignClient.getMember(2001L, TENANT)).thenReturn(ok);
        MemberApiDtos.MemberBrief disabled = new MemberApiDtos.MemberBrief();
        disabled.setId(2002L);
        disabled.setStatus(0);
        when(memberFeignClient.getMember(2002L, TENANT)).thenReturn(disabled);
        when(memberFeignClient.getMember(999999L, TENANT)).thenReturn(null);

        CouponDtos.GrantRequest req = new CouponDtos.GrantRequest();
        req.setTemplateId(tplId);
        req.setMemberIds(Arrays.asList(999999L, 2002L, 2001L));
        req.setBizNo("BATCH-001");
        CouponDtos.GrantBatchVO vo = couponService.grantBatch(ctx(TENANT), req);

        assertThat(vo.getSuccessIds()).containsExactly(2001L);
        assertThat(vo.getSkippedIds()).isEmpty();
        assertThat(vo.getFailed()).hasSize(2);
        assertThat(vo.getFailed()).extracting(CouponDtos.FailedItem::getId).containsExactlyInAnyOrder(999999L, 2002L);
        assertThat(vo.getFailed()).anyMatch(f -> f.getId() == 999999L && f.getReason().contains("会员不存在"));
        assertThat(vo.getFailed()).anyMatch(f -> f.getId() == 2002L && f.getReason().contains("会员已停用"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance WHERE member_id = 999999", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance WHERE member_id = 2002", Integer.class)).isZero();
    }

    @Test
    @DisplayName("券包发放校验目标会员存在——不存在 40401，不生成券实例")
    void grantPackRejectsMissingMember() {
        Long tpl = enabledFixedTemplate(5, 10);
        ActivityDtos.ItemReq item = new ActivityDtos.ItemReq();
        item.setItemType("COUPON");
        item.setItemId(tpl);
        item.setQty(1);
        ActivityDtos.ActivityReq pack = new ActivityDtos.ActivityReq();
        pack.setName("券包-会员校验");
        pack.setActivityType("COUPON_PACK");
        pack.setRuleJson(json("{\"perMemberLimit\":10}"));
        pack.setStartTime(LocalDateTime.now().minusHours(1));
        pack.setEndTime(LocalDateTime.now().plusDays(10));
        pack.setItems(java.util.Collections.singletonList(item));
        Long packId = activityService.create(ctx(TENANT), pack, null).getId();
        activityService.updateStatus(ctx(TENANT), packId, "ENABLED");
        when(memberFeignClient.getMember(999999L, TENANT)).thenReturn(null);

        BizException e = catchThrowableOfType(
                () -> couponService.grantPack(TENANT, packId, 999999L, "PACK-MISS", 9001L), BizException.class);
        assertThat(e.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e.getMessage()).contains("会员不存在");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance WHERE member_id = 999999", Integer.class)).isZero();
    }

    @Test
    void failedOrderCannotRelockOrUnlockAnotherOrder() {
        Long tpl=enabledFixedTemplate(5,10);
        Long id=couponService.grantOne(TENANT,tpl,2001L,"MANUAL","guard",0L,1).getInstanceId();
        MarketingApiDtos.CouponOpReq abandoned=op(TENANT,id,"abandoned",2001L,600);
        abandoned.setCompensate(true);
        couponService.release(abandoned);
        assertThat(catchThrowableOfType(()->couponService.lock(abandoned),BizException.class)).isNotNull();
        couponService.lock(op(TENANT,id,"current",2001L,600));
        assertThat(couponService.release(abandoned).getLockedOrderNo()).isEqualTo("current");
    }
}
