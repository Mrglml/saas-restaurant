package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CouponDtos;
import com.restaurant.saas.marketing.entity.MktRewardRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 事件型发奖集成测试（CI 临时 MySQL 实例 + Flyway + MyBatis-Plus，Mock 会员/组织 Feign）：
 * 事件匹配与触发条件、幂等重放、每人一次、订单奖励按金额/次数、部分失败落 FAILED 与重试自愈、
 * 券+积分+成长值发放、租户/品牌/门店范围与组织降级、分页筛选。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class RewardServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Long TENANT = 1L;

    @Autowired
    private RewardService rewardService;
    @Autowired
    private ActivityService activityService;
    @Autowired
    private CouponService couponService;
    @Autowired
    private MarketingCache cache;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private OrgFeignClient orgFeignClient;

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

    private Long enableTemplate(String ruleJson, int quotaTotal) {
        CouponDtos.CouponTemplateReq r = new CouponDtos.CouponTemplateReq();
        r.setName("满50减10券");
        r.setRuleJson(json(ruleJson));
        r.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        r.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        r.setQuotaTotal(quotaTotal);
        ActivityDtos.ActivityVO vo = couponService.createTemplate(ctx(TENANT), r);
        couponService.updateTemplateStatus(ctx(TENANT), vo.getId(), "ENABLED");
        return vo.getId();
    }

    private Long noThresholdTemplate(int quotaTotal) {
        return enableTemplate("{\"couponType\":\"NO_THRESHOLD\",\"thresholdAmount\":0.00,\"discountAmount\":5.00,"
                + "\"discountRate\":1.00,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":7,\"perMemberLimit\":5}", quotaTotal);
    }

    private Long enableReward(Long tenantId, String type, String ruleJson) {
        return createReward(tenantId, type, ruleJson, "TENANT", tenantId, true);
    }

    private Long createReward(Long tenantId, String type, String ruleJson, String scopeType, Long scopeId, boolean enable) {
        ActivityDtos.ActivityReq req = new ActivityDtos.ActivityReq();
        req.setName(type + "-活动");
        req.setActivityType(type);
        req.setScopeType(scopeType);
        req.setScopeId(scopeId);
        req.setRuleJson(json(ruleJson));
        req.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        req.setEndTime(LocalDateTime.now().plusDays(10).withNano(0));
        ActivityDtos.ActivityVO vo = activityService.create(ctx(tenantId), req, null);
        if (enable) {
            activityService.updateStatus(ctx(tenantId), vo.getId(), "ENABLED");
        }
        return vo.getId();
    }

    private MarketingApiDtos.DispatchReq req(Long tenantId, Long memberId, String eventType, String bizKey) {
        MarketingApiDtos.DispatchReq r = new MarketingApiDtos.DispatchReq();
        r.setTenantId(tenantId);
        r.setMemberId(memberId);
        r.setEventType(eventType);
        r.setBizKey(bizKey);
        return r;
    }

    private int recordCount() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_reward_record", Integer.class);
        return c == null ? 0 : c;
    }

    private int couponCount() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance", Integer.class);
        return c == null ? 0 : c;
    }

    // ===================== 校验与空会员 =====================

    @Test
    @DisplayName("dispatch 参数校验 40001；memberId 为空/非正直接返回未处理")
    void dispatchValidationAndEmptyMember() {
        BizException nullReq = catchThrowableOfType(() -> rewardService.dispatch(null), BizException.class);
        assertThat(nullReq.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(nullReq.getMessage()).isEqualTo("tenantId/eventType/bizKey 必填");

        assertBad(req(null, 2001L, "REGISTER", "K-1"));
        assertBad(req(TENANT, 2001L, " ", "K-1"));
        assertBad(req(TENANT, 2001L, "REGISTER", ""));

        MarketingApiDtos.DispatchResp noMember = rewardService.dispatch(req(TENANT, null, "REGISTER", "K-1"));
        assertThat(noMember.getHandled()).isFalse();
        assertThat(noMember.getOrderRewardApplied()).isFalse();
        assertThat(noMember.getApplied()).isEmpty();
        MarketingApiDtos.DispatchResp zeroMember = rewardService.dispatch(req(TENANT, 0L, "REGISTER", "K-1"));
        assertThat(zeroMember.getHandled()).isFalse();
        assertThat(recordCount()).isZero();
    }

    private void assertBad(MarketingApiDtos.DispatchReq req) {
        BizException e = catchThrowableOfType(() -> rewardService.dispatch(req), BizException.class);
        assertThat(e.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e.getMessage()).isEqualTo("tenantId/eventType/bizKey 必填");
    }

    // ===================== 注册事件：券 + 积分 + 成长值 =====================

    @Test
    @DisplayName("REGISTER 发奖：按 rewards 顺序发券(qty) / 加积分 / 加成长，写 SUCCESS 记录并透传 bizNo 序号")
    void registerEventAppliesCouponPointsAndGrowth() {
        Long tplId = noThresholdTemplate(10);
        Long actId = enableReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":["
                        + "{\"type\":\"COUPON\",\"activityId\":" + tplId + ",\"qty\":2},"
                        + "{\"type\":\"POINT\",\"points\":50},{\"type\":\"GROWTH\",\"growth\":10}]}");

        MarketingApiDtos.DispatchResp resp = rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-2001"));

        assertThat(resp.getHandled()).isTrue();
        assertThat(resp.getOrderRewardApplied()).isFalse();
        assertThat(resp.getApplied()).hasSize(1);
        MarketingApiDtos.AppliedReward applied = resp.getApplied().get(0);
        assertThat(applied.getActivityId()).isEqualTo(actId);
        assertThat(applied.getStatus()).isEqualTo("SUCCESS");
        assertThat(applied.getPoints()).isEqualTo(50);
        assertThat(applied.getGrowth()).isEqualTo(10);
        assertThat(applied.getCoupons()).hasSize(2);
        assertThat(applied.getCoupons().get(0).getSkipped()).isFalse();
        assertThat(applied.getCoupons().get(0).getCode()).isNotEqualTo(applied.getCoupons().get(1).getCode());

        ArgumentCaptor<MemberApiDtos.PointsReq> pc = ArgumentCaptor.forClass(MemberApiDtos.PointsReq.class);
        verify(memberFeignClient).pointsAdd(pc.capture());
        assertThat(pc.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(pc.getValue().getMemberId()).isEqualTo(2001L);
        assertThat(pc.getValue().getPoints()).isEqualTo(50);
        assertThat(pc.getValue().getBizNo()).isEqualTo("REG-2001-A" + actId + "-2");
        assertThat(pc.getValue().getRemark()).isEqualTo("活动奖励:NEW_MEMBER_GIFT-活动");

        ArgumentCaptor<MemberApiDtos.GrowthReq> gc = ArgumentCaptor.forClass(MemberApiDtos.GrowthReq.class);
        verify(memberFeignClient).growthAdd(gc.capture());
        assertThat(gc.getValue().getGrowth()).isEqualTo(10);
        assertThat(gc.getValue().getBizNo()).isEqualTo("REG-2001-A" + actId + "-3-G");

        // 奖励记录
        Map<String, Object> rec = jdbc.queryForMap("SELECT * FROM mkt_reward_record");
        assertThat(rec.get("TENANT_ID")).isEqualTo(TENANT);
        assertThat(rec.get("MEMBER_ID")).isEqualTo(2001L);
        assertThat(rec.get("ACTIVITY_ID")).isEqualTo(actId);
        assertThat(rec.get("BIZ_KEY")).isEqualTo("REG-2001");
        assertThat(rec.get("BIZ_TYPE")).isEqualTo("REGISTER");
        assertThat(rec.get("STATUS")).isEqualTo("SUCCESS");
        assertThat(rec.get("FAIL_REASON")).isEqualTo("");
        String rewardsJson = (String) rec.get("REWARDS_JSON");
        assertThat(rewardsJson).contains("\"type\":\"COUPON\"").contains("\"activityId\":" + tplId)
                .contains("\"qty\":2").contains("\"points\":50").contains("\"growth\":10");

        // 券实例与发放日志
        assertThat(couponCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance WHERE member_id = 2001 AND activity_id = ? AND grant_type = 'REWARD' AND status = 'UNUSED'",
                Integer.class, tplId)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT biz_no FROM mkt_coupon_grant_log ORDER BY id", String.class))
                .containsExactly("REG-2001-A" + actId + "-1#1", "REG-2001-A" + actId + "-1#2");
        assertThat(jdbc.queryForObject("SELECT quota_used FROM mkt_activity WHERE id = ?", Integer.class, tplId)).isEqualTo(2);
    }

    @Test
    @DisplayName("幂等重放：同 bizKey 再次 dispatch 不重复发奖/写记录/调会员服务")
    void dispatchIdempotentReplaySameBizKey() {
        Long actId = enableReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":false,\"rewards\":[{\"type\":\"POINT\",\"points\":20}]}");

        MarketingApiDtos.DispatchResp first = rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-1"));
        MarketingApiDtos.DispatchResp replay = rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-1"));

        assertThat(first.getHandled()).isTrue();
        assertThat(first.getApplied().get(0).getActivityId()).isEqualTo(actId);
        assertThat(replay.getHandled()).isFalse();
        assertThat(replay.getOrderRewardApplied()).isFalse();
        assertThat(replay.getApplied()).isEmpty();
        verify(memberFeignClient, times(1)).pointsAdd(any());
        assertThat(recordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("每人一次：默认 oncePerMember=true 时新 bizKey 不再发；其他会员不受影响")
    void oncePerMemberDefaultsTrueSkipsSecondEvent() {
        enableReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"rewards\":[{\"type\":\"POINT\",\"points\":5}]}");

        assertThat(rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-1")).getHandled()).isTrue();
        MarketingApiDtos.DispatchResp second = rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-2"));
        assertThat(second.getHandled()).isFalse();
        assertThat(second.getApplied()).isEmpty();

        MarketingApiDtos.DispatchResp other = rewardService.dispatch(req(TENANT, 2002L, "REGISTER", "REG-1"));
        assertThat(other.getHandled()).isTrue();

        verify(memberFeignClient, times(2)).pointsAdd(any());
        assertThat(jdbc.queryForList("SELECT biz_key FROM mkt_reward_record ORDER BY id", String.class))
                .containsExactly("REG-1", "REG-1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_reward_record WHERE member_id = 2001", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("oncePerMember=false：同一会员不同 bizKey 可重复获奖")
    void oncePerMemberFalseAllowsRepeat() {
        enableReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":false,\"rewards\":[{\"type\":\"POINT\",\"points\":5}]}");

        assertThat(rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-A")).getHandled()).isTrue();
        assertThat(rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-B")).getHandled()).isTrue();

        verify(memberFeignClient, times(2)).pointsAdd(any());
        assertThat(jdbc.queryForList("SELECT biz_key FROM mkt_reward_record ORDER BY id", String.class))
                .containsExactly("REG-A", "REG-B");
    }

    // ===================== 订单类奖励 =====================

    @Test
    @DisplayName("ORDER_REWARD：按实付金额向下取整发积分/成长；重放幂等且 orderRewardApplied=true")
    void payOrderRewardComputesByAmount() {
        Long actId = enableReward(TENANT, "ORDER_REWARD",
                "{\"triggerEvent\":\"PAY_SUCCESS\",\"pointsPerYuan\":1,\"growthPerYuan\":2}");

        MarketingApiDtos.DispatchReq req = req(TENANT, 2001L, "PAY_SUCCESS", "PAY-O1");
        req.setAmount(new BigDecimal("45.50"));
        MarketingApiDtos.DispatchResp resp = rewardService.dispatch(req);

        assertThat(resp.getHandled()).isTrue();
        assertThat(resp.getOrderRewardApplied()).isTrue();
        assertThat(resp.getApplied()).hasSize(1);
        assertThat(resp.getApplied().get(0).getActivityId()).isEqualTo(actId);
        assertThat(resp.getApplied().get(0).getPoints()).isEqualTo(45);
        assertThat(resp.getApplied().get(0).getGrowth()).isEqualTo(91);

        ArgumentCaptor<MemberApiDtos.PointsReq> pc = ArgumentCaptor.forClass(MemberApiDtos.PointsReq.class);
        verify(memberFeignClient).pointsAdd(pc.capture());
        assertThat(pc.getValue().getPoints()).isEqualTo(45);
        assertThat(pc.getValue().getBizNo()).isEqualTo("PAY-O1-A" + actId + "-1");
        ArgumentCaptor<MemberApiDtos.GrowthReq> gc = ArgumentCaptor.forClass(MemberApiDtos.GrowthReq.class);
        verify(memberFeignClient).growthAdd(gc.capture());
        assertThat(gc.getValue().getGrowth()).isEqualTo(91);
        assertThat(gc.getValue().getBizNo()).isEqualTo("PAY-O1-A" + actId + "-2-G");
        assertThat(jdbc.queryForObject("SELECT biz_type FROM mkt_reward_record", String.class)).isEqualTo("PAY_SUCCESS");

        // 同一支付回调重放：不重复发奖，但 orderRewardApplied=true 供 pay 判定已发
        MarketingApiDtos.DispatchResp replay = rewardService.dispatch(req);
        assertThat(replay.getHandled()).isFalse();
        assertThat(replay.getOrderRewardApplied()).isTrue();
        assertThat(replay.getApplied()).isEmpty();
        verify(memberFeignClient, times(1)).pointsAdd(any());
        verify(memberFeignClient, times(1)).growthAdd(any());
        assertThat(recordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("ORDER_FULL_AMOUNT_REWARD：FULL_AMOUNT 达到门槛才发，未达/空金额不发")
    void fullAmountRewardRequiresThreshold() {
        Long actId = enableReward(TENANT, "ORDER_FULL_AMOUNT_REWARD",
                "{\"thresholdAmount\":100,\"rewards\":[{\"type\":\"POINT\",\"points\":20}]}");

        MarketingApiDtos.DispatchReq below = req(TENANT, 2001L, "FULL_AMOUNT", "FA-1");
        below.setAmount(new BigDecimal("99.99"));
        MarketingApiDtos.DispatchResp r1 = rewardService.dispatch(below);
        assertThat(r1.getHandled()).isFalse();
        assertThat(r1.getApplied()).isEmpty();
        assertThat(r1.getOrderRewardApplied()).isFalse();
        verify(memberFeignClient, never()).pointsAdd(any());

        MarketingApiDtos.DispatchReq exact = req(TENANT, 2001L, "FULL_AMOUNT", "FA-2");
        exact.setAmount(new BigDecimal("100.00"));
        MarketingApiDtos.DispatchResp r2 = rewardService.dispatch(exact);
        assertThat(r2.getHandled()).isTrue();
        assertThat(r2.getApplied().get(0).getActivityId()).isEqualTo(actId);
        assertThat(r2.getApplied().get(0).getPoints()).isEqualTo(20);
        assertThat(r2.getOrderRewardApplied()).isFalse();
        verify(memberFeignClient, times(1)).pointsAdd(any());
        assertThat(recordCount()).isEqualTo(1);

        // 金额为空按 0 处理
        MarketingApiDtos.DispatchResp r3 = rewardService.dispatch(req(TENANT, 2001L, "FULL_AMOUNT", "FA-3"));
        assertThat(r3.getHandled()).isFalse();
        assertThat(recordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("ORDER_FULL_TIMES_REWARD：FULL_TIMES 累计次数达到 times 才发")
    void fullTimesRewardRequiresOrderTimes() {
        Long actId = enableReward(TENANT, "ORDER_FULL_TIMES_REWARD",
                "{\"times\":3,\"rewards\":[{\"type\":\"GROWTH\",\"growth\":30}]}");

        MarketingApiDtos.DispatchReq times2 = req(TENANT, 2001L, "FULL_TIMES", "FT-1");
        times2.setOrderTimes(2);
        assertThat(rewardService.dispatch(times2).getHandled()).isFalse();

        assertThat(rewardService.dispatch(req(TENANT, 2001L, "FULL_TIMES", "FT-2")).getHandled()).isFalse();

        MarketingApiDtos.DispatchReq times3 = req(TENANT, 2001L, "FULL_TIMES", "FT-3");
        times3.setOrderTimes(3);
        MarketingApiDtos.DispatchResp resp = rewardService.dispatch(times3);
        assertThat(resp.getHandled()).isTrue();
        assertThat(resp.getApplied().get(0).getActivityId()).isEqualTo(actId);
        assertThat(resp.getApplied().get(0).getGrowth()).isEqualTo(30);
        verify(memberFeignClient, times(1)).growthAdd(any());
        assertThat(recordCount()).isEqualTo(1);
    }

    // ===================== 失败与重试 =====================

    @Test
    @DisplayName("部分失败：已发券保留、积分失败记录 FAILED；修复后 retry 补发积分且券幂等跳过")
    void partialFailureRecordsFailedAndRetryRecovers() {
        Long tplId = noThresholdTemplate(10);
        Long actId = enableReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":["
                        + "{\"type\":\"COUPON\",\"activityId\":" + tplId + ",\"qty\":1},"
                        + "{\"type\":\"POINT\",\"points\":10}]}");
        doThrow(new RuntimeException("积分服务异常")).when(memberFeignClient).pointsAdd(any());

        MarketingApiDtos.DispatchResp resp = rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-F1"));

        assertThat(resp.getHandled()).isTrue();
        MarketingApiDtos.AppliedReward applied = resp.getApplied().get(0);
        assertThat(applied.getStatus()).isEqualTo("FAILED");
        assertThat(applied.getReason()).contains("依赖服务不可用，请稍后重试");
        assertThat(applied.getPoints()).isZero();
        assertThat(applied.getCoupons()).hasSize(1);
        assertThat(applied.getCoupons().get(0).getSkipped()).isFalse();
        assertThat(couponCount()).isEqualTo(1);
        Map<String, Object> rec = jdbc.queryForMap("SELECT * FROM mkt_reward_record");
        assertThat(rec.get("STATUS")).isEqualTo("FAILED");
        assertThat((String) rec.get("FAIL_REASON")).contains("依赖服务不可用，请稍后重试");

        Long recId = jdbc.queryForObject("SELECT id FROM mkt_reward_record", Long.class);
        doAnswer(inv -> null).when(memberFeignClient).pointsAdd(any());
        MktRewardRecord retried = rewardService.retry(ctx(TENANT), recId);

        assertThat(retried.getStatus()).isEqualTo("SUCCESS");
        assertThat(retried.getFailReason()).isEqualTo("");
        assertThat(retried.getActivityId()).isEqualTo(actId);
        verify(memberFeignClient, times(2)).pointsAdd(any());
        assertThat(couponCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_reward_record WHERE id = ?", String.class, recId))
                .isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("retry：SUCCESS 记录直接返回不重发；跨租户/记录不存在 40401")
    void retryIdempotentAndScoped() {
        enableReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":false,\"rewards\":[{\"type\":\"POINT\",\"points\":5}]}");
        rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-R1"));
        Long recId = jdbc.queryForObject("SELECT id FROM mkt_reward_record", Long.class);

        MktRewardRecord again = rewardService.retry(ctx(TENANT), recId);
        assertThat(again.getStatus()).isEqualTo("SUCCESS");
        verify(memberFeignClient, times(1)).pointsAdd(any());

        BizException crossTenant = catchThrowableOfType(
                () -> rewardService.retry(ctx(2L), recId), BizException.class);
        assertThat(crossTenant.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(crossTenant.getMessage()).isEqualTo("发奖记录不存在");

        BizException missing = catchThrowableOfType(
                () -> rewardService.retry(ctx(TENANT), 999999L), BizException.class);
        assertThat(missing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ===================== 范围/降级/状态 =====================

    @Test
    @DisplayName("数据范围：租户+品牌命中（门店反查品牌）、组织不可用降级仅租户范围、跨租户活动不触发")
    void dispatchScopeBrandResolutionAndOrgDegradation() {
        Long t1 = enableReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"POINT\",\"points\":5}]}");
        Long b11 = createReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"POINT\",\"points\":11}]}",
                "BRAND", 11L, true);
        Long b12 = createReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"POINT\",\"points\":12}]}",
                "BRAND", 12L, true);
        enableReward(2L, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"POINT\",\"points\":99}]}");

        OrgStoreDTO store = new OrgStoreDTO();
        store.setId(101L);
        store.setTenantId(TENANT);
        store.setBrandId(11L);
        when(orgFeignClient.getStore(101L)).thenReturn(store);

        MarketingApiDtos.DispatchReq req = req(TENANT, 2001L, "REGISTER", "REG-1");
        req.setStoreId(101L);
        MarketingApiDtos.DispatchResp resp = rewardService.dispatch(req);

        assertThat(resp.getHandled()).isTrue();
        assertThat(resp.getApplied()).hasSize(2);
        assertThat(resp.getApplied()).extracting(MarketingApiDtos.AppliedReward::getActivityId)
                .containsExactlyInAnyOrder(t1, b11);
        assertThat(resp.getApplied()).extracting(MarketingApiDtos.AppliedReward::getActivityId).doesNotContain(b12);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_reward_record WHERE tenant_id = 1", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_reward_record WHERE tenant_id = 2", Integer.class)).isZero();
        ArgumentCaptor<MemberApiDtos.PointsReq> pc = ArgumentCaptor.forClass(MemberApiDtos.PointsReq.class);
        verify(memberFeignClient, times(2)).pointsAdd(pc.capture());
        assertThat(pc.getAllValues()).extracting(MemberApiDtos.PointsReq::getPoints).containsExactlyInAnyOrder(5, 11);

        // 组织服务异常：降级为仅匹配 TENANT/STORE 范围，品牌活动不再命中
        doThrow(new RuntimeException("org down")).when(orgFeignClient).getStore(anyLong());
        MarketingApiDtos.DispatchReq req2 = req(TENANT, 2002L, "REGISTER", "REG-2");
        req2.setStoreId(101L);
        MarketingApiDtos.DispatchResp degraded = rewardService.dispatch(req2);
        assertThat(degraded.getHandled()).isTrue();
        assertThat(degraded.getApplied()).hasSize(1);
        assertThat(degraded.getApplied().get(0).getActivityId()).isEqualTo(t1);
        verify(memberFeignClient, times(3)).pointsAdd(any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_reward_record", Integer.class)).isEqualTo(3);
    }

    @Test
    @DisplayName("活动状态与时间窗：DRAFT 或已过结束时间不参与发送")
    void draftOrExpiredActivityNotDispatched() {
        Long draftId = createReward(TENANT, "NEW_MEMBER_GIFT",
                "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"POINT\",\"points\":5}]}",
                "TENANT", TENANT, false);

        assertThat(rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-D1")).getHandled()).isFalse();
        assertThat(recordCount()).isZero();

        jdbc.update("UPDATE mkt_activity SET status = 'ENABLED', start_time = ?, end_time = ? WHERE id = ?",
                LocalDateTime.now().minusDays(2), LocalDateTime.now().minusDays(1), draftId);
        cache.evictTenant(TENANT);
        assertThat(rewardService.dispatch(req(TENANT, 2001L, "REGISTER", "REG-D2")).getHandled()).isFalse();
        verify(memberFeignClient, never()).pointsAdd(any());
        assertThat(recordCount()).isZero();
    }

    @Test
    @DisplayName("事件映射：OPEN_CARD 命中开卡礼、JOIN_MEMBER 命中入会礼，无关事件不触发")
    void eventTriggerMappingOpenCardAndJoinMember() {
        Long cardId = enableReward(TENANT, "OPEN_CARD_GIFT",
                "{\"triggerEvent\":\"OPEN_CARD\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"POINT\",\"points\":8}]}");
        Long joinId = enableReward(TENANT, "JOIN_MEMBER_GIFT",
                "{\"triggerEvent\":\"JOIN_MEMBER\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"GROWTH\",\"growth\":6}]}");

        MarketingApiDtos.DispatchResp card = rewardService.dispatch(req(TENANT, 2001L, "OPEN_CARD", "CARD-1"));
        assertThat(card.getHandled()).isTrue();
        assertThat(card.getApplied().get(0).getActivityId()).isEqualTo(cardId);
        assertThat(card.getApplied().get(0).getPoints()).isEqualTo(8);

        MarketingApiDtos.DispatchResp join = rewardService.dispatch(req(TENANT, 2002L, "JOIN_MEMBER", "JOIN-1"));
        assertThat(join.getHandled()).isTrue();
        assertThat(join.getApplied().get(0).getActivityId()).isEqualTo(joinId);
        assertThat(join.getApplied().get(0).getGrowth()).isEqualTo(6);

        assertThat(rewardService.dispatch(req(TENANT, 2001L, "SIGN_IN", "SIGN-1")).getHandled()).isFalse();
        assertThat(recordCount()).isEqualTo(2);
        verify(memberFeignClient, times(1)).pointsAdd(any());
        verify(memberFeignClient, times(1)).growthAdd(any());
    }

    // ===================== 分页 =====================

    @Test
    @DisplayName("奖励记录分页：租户隔离、按 id 倒序、会员/活动/状态筛选与边界分页参数")
    void pageRecordsScopedByTenantAndFilters() {
        insertRecord(TENANT, 2001L, 100L, "K-1", "SUCCESS");
        insertRecord(TENANT, 2001L, 100L, "K-2", "FAILED");
        insertRecord(TENANT, 2002L, 101L, "K-3", "SUCCESS");
        insertRecord(2L, 2001L, 100L, "K-4", "SUCCESS");

        PageResult<MktRewardRecord> all = rewardService.pageRecords(ctx(TENANT), 1, 10, null, null, null);
        assertThat(all.getTotal()).isEqualTo(3);
        assertThat(all.getList()).extracting(MktRewardRecord::getBizKey).containsExactly("K-3", "K-2", "K-1");

        PageResult<MktRewardRecord> byMember = rewardService.pageRecords(ctx(TENANT), 1, 10, 2001L, null, null);
        assertThat(byMember.getTotal()).isEqualTo(2);

        PageResult<MktRewardRecord> failed = rewardService.pageRecords(ctx(TENANT), 1, 10, null, null, "FAILED");
        assertThat(failed.getTotal()).isEqualTo(1);
        assertThat(failed.getList().get(0).getBizKey()).isEqualTo("K-2");

        assertThat(rewardService.pageRecords(ctx(TENANT), 1, 10, 2002L, 101L, "SUCCESS").getTotal()).isEqualTo(1);
        assertThat(rewardService.pageRecords(ctx(TENANT), 1, 10, 2002L, 100L, null).getTotal()).isZero();
        assertThat(rewardService.pageRecords(ctx(2L), 1, 10, null, null, null).getTotal()).isEqualTo(1);

        PageResult<MktRewardRecord> clamped = rewardService.pageRecords(ctx(TENANT), 0, 2, null, null, null);
        assertThat(clamped.getList()).hasSize(2);
    }

    @Test
    @DisplayName("奖励记录按数据范围收敛（门店仅本店会员、memberId 越权空页、ALL 全量）；retry 越权 40301")
    void pageRecordsScopedAndRetryScopeDenied() {
        insertRecord(TENANT, 1001L, 100L, "K-S101", "SUCCESS");
        insertRecord(TENANT, 1002L, 100L, "K-S102", "SUCCESS");
        insertRecord(TENANT, 1002L, 100L, "K-S102-F", "FAILED");
        Long failedId = jdbc.queryForObject("SELECT id FROM mkt_reward_record WHERE biz_key = 'K-S102-F'", Long.class);
        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), anyInt())).thenAnswer(inv -> {
            Object brandId = inv.getArgument(1);
            Object storeIds = inv.getArgument(2);
            if (brandId instanceof Number) return new ArrayList<>(Arrays.asList(1001L, 1002L));
            if (storeIds instanceof List) {
                List<?> ids = (List<?>) storeIds;
                if (ids.contains(101L)) return new ArrayList<>(Collections.singletonList(1001L));
                if (ids.contains(102L)) return new ArrayList<>(Collections.singletonList(1002L));
            }
            return new ArrayList<Long>();
        });
        UserContext s101 = scopeCtx(TENANT, "STORE", 3L, 101L);
        UserContext s102 = scopeCtx(TENANT, "STORE", 4L, 102L);

        // 门店 101 仅见本店会员 1001 的记录
        PageResult<MktRewardRecord> p101 = rewardService.pageRecords(s101, 1, 20, null, null, null);
        assertThat(p101.getTotal()).isEqualTo(1);
        assertThat(p101.getList()).extracting(MktRewardRecord::getBizKey).containsExactly("K-S101");
        assertThat(p101.getList().get(0).getMemberId()).isEqualTo(1001L);
        // 指定范围外 memberId=1002 → 空页（不暴露存在性/记录）
        assertThat(rewardService.pageRecords(s101, 1, 20, 1002L, null, null).getTotal()).isZero();
        // 指定本店会员 1001 → 1 条
        assertThat(rewardService.pageRecords(s101, 1, 20, 1001L, null, null).getTotal()).isEqualTo(1);
        // 门店 102 仅见 1002 的 2 条（SUCCESS + FAILED）
        assertThat(rewardService.pageRecords(s102, 1, 20, null, null, null).getTotal()).isEqualTo(2);
        assertThat(rewardService.pageRecords(s102, 1, 20, null, null, "FAILED").getTotal()).isEqualTo(1);
        // ALL 全量 3 条
        assertThat(rewardService.pageRecords(ctx(TENANT), 1, 20, null, null, null).getTotal()).isEqualTo(3);
        // 空范围：零记录且不抛 IN () 异常
        assertThat(rewardService.pageRecords(scopeCtx(TENANT, "STORE", 5L, 999L), 1, 20, null, null, null).getTotal())
                .isZero();
        // 跨租户隔离不受影响
        assertThat(rewardService.pageRecords(ctx(2L), 1, 20, null, null, null).getTotal()).isZero();

        // retry 越权：门店 101 重试 102 店会员的失败记录 → 40301，不改记录状态
        BizException denied = catchThrowableOfType(() -> rewardService.retry(s101, failedId), BizException.class);
        assertThat(denied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(denied.getMessage()).contains("超出数据范围");
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_reward_record WHERE id = ?", String.class, failedId))
                .isEqualTo("FAILED");
        // 本店门店 102 / ALL 通过范围校验进入业务（活动 100 不存在 → 40401，非 40301）
        BizException biz = catchThrowableOfType(() -> rewardService.retry(s102, failedId), BizException.class);
        assertThat(biz.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(biz.getMessage()).contains("活动不存在");
        BizException bizAll = catchThrowableOfType(() -> rewardService.retry(ctx(TENANT), failedId), BizException.class);
        assertThat(bizAll.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    private static UserContext scopeCtx(Long tenantId, String scope, Long userId, Long... storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(userId);
        c.setDataScope(scope);
        c.setStoreIds(new ArrayList<>(Arrays.asList(storeIds)));
        return c;
    }

    private void insertRecord(Long tenantId, Long memberId, Long activityId, String bizKey, String status) {
        jdbc.update("INSERT INTO mkt_reward_record (tenant_id, member_id, activity_id, biz_key, biz_type, rewards_json, status, fail_reason) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", tenantId, memberId, activityId, bizKey, "REGISTER", "{}", status,
                "FAILED".equals(status) ? "失败" : "");
    }
}
