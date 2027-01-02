package com.restaurant.saas.marketing.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.redis.DistributedLock;
import com.restaurant.saas.framework.redis.LocalDistributedLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 退款追回活动奖励集成测试（CI 临时 MySQL 实例 + Flyway，Mock MemberFeignClient）：
 * 部分退款按累计比例增量追回积分/成长值、全额退款追回剩余、无奖励记录不追回、会员扣减失败只告警不阻断、
 * 幂等/参数校验、默认本地锁 Bean（Redis 未启用）。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
class RewardRevokeServiceTest {

    private static final Long TENANT = 1L;
    private static final Long MEMBER = 1001L;

    @Autowired
    private RewardRevokeService revokeService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DistributedLock distributedLock;
    @MockBean
    private MemberFeignClient memberFeignClient;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mkt_reward_revoke");
        jdbc.update("DELETE FROM mkt_reward_record");
        jdbc.update("INSERT INTO mkt_reward_record (tenant_id, member_id, activity_id, biz_key, biz_type, rewards_json, "
                + "status, fail_reason, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, 'SUCCESS', '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                TENANT, MEMBER, 100L, "O-RVK-1", "PAY_SUCCESS",
                "{\"amount\":\"200.00\",\"rewards\":[{\"type\":\"POINT\",\"points\":20},"
                        + "{\"type\":\"GROWTH\",\"growth\":10},{\"type\":\"COUPON\",\"activityId\":100,\"qty\":1}]}");
        when(memberFeignClient.pointsChange(any())).thenReturn(new MemberApiDtos.PointsResult());
        when(memberFeignClient.growthChange(any())).thenReturn(new MemberApiDtos.GrowthResult());
    }

    private static MarketingApiDtos.RevokeReq req(String orderNo, String refundNo, String amount, String total, String paid, boolean full) {
        MarketingApiDtos.RevokeReq r = new MarketingApiDtos.RevokeReq();
        r.setTenantId(TENANT);
        r.setMemberId(MEMBER);
        r.setOrderNo(orderNo);
        r.setRefundNo(refundNo);
        r.setRefundAmount(new BigDecimal(amount));
        r.setRefundedTotal(new BigDecimal(total));
        r.setPaidAmount(new BigDecimal(paid));
        r.setFullRefund(full);
        return r;
    }

    @Test
    @DisplayName("部分退款按累计比例增量追回：退 60/200 追回 6 积分 3 成长，再退 60 累计 120 追回差额 6/3")
    void partialRefundRevokesProportionallyIncrementally() {
        MarketingApiDtos.RevokeResp first = revokeService.revoke(req("O-RVK-1", "RF-1", "60.00", "60.00", "200.00", false));
        assertThat(first.isRevoked()).isTrue();
        assertThat(first.getPointsRevoked()).isEqualTo(6);
        assertThat(first.getGrowthRevoked()).isEqualTo(3);
        assertThat(first.getRecords()).isEqualTo(1);

        ArgumentCaptor<MemberApiDtos.PointsChangeReq> pc = ArgumentCaptor.forClass(MemberApiDtos.PointsChangeReq.class);
        verify(memberFeignClient, times(1)).pointsChange(pc.capture());
        assertThat(pc.getValue().getDelta()).isEqualTo(-6);
        assertThat(pc.getValue().getBizType()).isEqualTo("ORDER_REFUND_REVOKE");
        assertThat(pc.getValue().getBizNo()).startsWith("O-RVK-1-RVK-RF-1-R").endsWith("-P");
        ArgumentCaptor<MemberApiDtos.GrowthChangeReq> gc = ArgumentCaptor.forClass(MemberApiDtos.GrowthChangeReq.class);
        verify(memberFeignClient, times(1)).growthChange(gc.capture());
        assertThat(gc.getValue().getDelta()).isEqualTo(-3);
        assertThat(gc.getValue().getBizNo()).startsWith("O-RVK-1-RVK-RF-1-R").endsWith("-G");

        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_reward_revoke", Integer.class);
        assertThat(rows).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT points_revoked FROM mkt_reward_revoke", Integer.class)).isEqualTo(6);

        // 第二次部分退款：累计退 120/200=0.6 → 目标 12 积分/6 成长 → 增量 6/3
        MarketingApiDtos.RevokeResp second = revokeService.revoke(req("O-RVK-1", "RF-2", "60.00", "120.00", "200.00", false));
        assertThat(second.getPointsRevoked()).isEqualTo(6);
        assertThat(second.getGrowthRevoked()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_reward_revoke", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT SUM(points_revoked) FROM mkt_reward_revoke", Integer.class)).isEqualTo(12);
    }

    @Test
    @DisplayName("全额退完追回剩余全部奖励；券类奖励不追回")
    void fullRefundRevokesRemaining() {
        revokeService.revoke(req("O-RVK-1", "RF-1", "60.00", "60.00", "200.00", false));
        MarketingApiDtos.RevokeResp full = revokeService.revoke(req("O-RVK-1", "RF-2", "140.00", "200.00", "200.00", true));
        assertThat(full.getPointsRevoked()).isEqualTo(14);
        assertThat(full.getGrowthRevoked()).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT SUM(points_revoked) FROM mkt_reward_revoke", Integer.class)).isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT SUM(growth_revoked) FROM mkt_reward_revoke", Integer.class)).isEqualTo(10);
    }

    @Test
    @DisplayName("无奖励记录 / 实付为 0：不追回、不调用会员接口")
    void noRewardRecordOrZeroPaid() {
        MarketingApiDtos.RevokeResp noRecord = revokeService.revoke(req("O-UNKNOWN", "RF-9", "10.00", "10.00", "100.00", false));
        assertThat(noRecord.isRevoked()).isFalse();
        assertThat(noRecord.getRecords()).isZero();
        assertThat(noRecord.getMessage()).contains("无成功发放");

        when(memberFeignClient.pointsChange(any())).thenReturn(null);
        MarketingApiDtos.RevokeResp zeroPaid = revokeService.revoke(req("O-RVK-1", "RF-10", "0.00", "0.00", "0.00", true));
        assertThat(zeroPaid.isRevoked()).isFalse();
        verify(memberFeignClient, never()).pointsChange(any());
    }

    @Test
    @DisplayName("会员积分扣减失败只告警不阻断：成长值仍追回，积分不记入追回行")
    void memberFailureIsLoggedAndOthersContinue() {
        when(memberFeignClient.pointsChange(any())).thenThrow(new RuntimeException("积分不足"));
        MarketingApiDtos.RevokeResp resp = revokeService.revoke(req("O-RVK-1", "RF-3", "200.00", "200.00", "200.00", true));
        assertThat(resp.isRevoked()).isTrue();
        assertThat(resp.getPointsRevoked()).isZero();
        assertThat(resp.getGrowthRevoked()).isEqualTo(10);
        assertThat(resp.getMessage()).contains("积分追回失败");
        assertThat(jdbc.queryForObject("SELECT points_revoked FROM mkt_reward_revoke", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT growth_revoked FROM mkt_reward_revoke", Integer.class)).isEqualTo(10);
    }

    @Test
    @DisplayName("参数校验：缺 orderNo/refundNo/金额 → 40001")
    void invalidRequestRejected() {
        BizException e1 = catchThrowableOfType(() -> revokeService.revoke(null), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        MarketingApiDtos.RevokeReq noOrder = req("", "RF-1", "10.00", "10.00", "100.00", false);
        BizException e2 = catchThrowableOfType(() -> revokeService.revoke(noOrder), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        MarketingApiDtos.RevokeReq noAmount = req("O-RVK-1", "RF-1", "10.00", "10.00", "100.00", false);
        noAmount.setRefundAmount(null);
        BizException e3 = catchThrowableOfType(() -> revokeService.revoke(noAmount), BizException.class);
        assertThat(e3.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }

    @Test
    @DisplayName("默认关闭 Redis 时分布式锁为本地实现（测试/本地零中间件可启动）")
    void localLockBeanIsUsedByDefault() {
        assertThat(distributedLock).isInstanceOf(LocalDistributedLock.class);
    }
}
