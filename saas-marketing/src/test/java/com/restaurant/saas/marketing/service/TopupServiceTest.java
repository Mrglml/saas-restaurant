package com.restaurant.saas.marketing.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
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
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 充值退款冲正集成测试（CI 临时 MySQL 实例 + Flyway，Mock MemberFeignClient）：
 * 全额冲回本金/赠金/赠积分并失效 UNUSED 赠券（不动 LOCKED/USED）、部分退款按比例向下取整、
 * 余额不足整体拒绝不落库、积分不足扣至 0 不阻塞、按 refundNo 幂等、无结算记录直接成功。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
class TopupServiceTest {

    private static final Long TENANT = 1L;
    private static final Long MEMBER = 1001L;

    @Autowired
    private TopupService topupService;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private OrgFeignClient orgFeignClient;

    private final AtomicReference<BigDecimal> balance = new AtomicReference<>(BigDecimal.ZERO);
    private final AtomicInteger points = new AtomicInteger(0);

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mkt_topup_revoke");
        jdbc.update("DELETE FROM mkt_coupon_grant_log");
        jdbc.update("DELETE FROM mkt_coupon_instance");
        balance.set(BigDecimal.ZERO);
        points.set(0);
        when(memberFeignClient.balanceAdd(any())).thenAnswer(inv -> {
            MemberApiDtos.BalanceReq r = inv.getArgument(0);
            BigDecimal after = balance.get().add(r.getAmount());
            balance.set(after);
            MemberApiDtos.BalanceResult res = new MemberApiDtos.BalanceResult();
            res.setMemberId(r.getMemberId());
            res.setBalance(after);
            return res;
        });
        when(memberFeignClient.pointsChange(any())).thenAnswer(inv -> {
            MemberApiDtos.PointsChangeReq r = inv.getArgument(0);
            int after = points.addAndGet(r.getDelta());
            if (after < 0) {
                points.set(after - r.getDelta());
                throw new BizException(ErrorCode.POINTS_NOT_ENOUGH, "积分不足");
            }
            MemberApiDtos.PointsResult res = new MemberApiDtos.PointsResult();
            res.setMemberId(r.getMemberId());
            res.setPoints(after);
            res.setBizNo(r.getBizNo());
            return res;
        });
        when(memberFeignClient.getMember(eq(MEMBER), eq(TENANT))).thenAnswer(inv -> {
            MemberApiDtos.MemberBrief m = new MemberApiDtos.MemberBrief();
            m.setId(MEMBER);
            m.setStatus(1);
            m.setPoints(points.get());
            m.setBalance(balance.get());
            return m;
        });
    }

    private MemberApiDtos.TopupSettlement settlement(boolean exists, String principal, String gift, int giftPoints, String bal) {
        MemberApiDtos.TopupSettlement st = new MemberApiDtos.TopupSettlement();
        st.setExists(exists);
        st.setMemberId(MEMBER);
        st.setPrincipal(new BigDecimal(principal));
        st.setGiftAmount(new BigDecimal(gift));
        st.setGiftPoints(giftPoints);
        st.setBalance(new BigDecimal(bal));
        st.setPoints(points.get());
        return st;
    }

    private MarketingApiDtos.TopupRevokeReq revokeReq(String payNo, String refundNo, String refundAmount, String payAmount, boolean full) {
        MarketingApiDtos.TopupRevokeReq r = new MarketingApiDtos.TopupRevokeReq();
        r.setTenantId(TENANT);
        r.setMemberId(MEMBER);
        r.setPayNo(payNo);
        r.setRefundNo(refundNo);
        r.setRefundAmount(new BigDecimal(refundAmount));
        r.setPayAmount(new BigDecimal(payAmount));
        r.setFullRefund(full);
        return r;
    }

    private void insertCoupon(long id, String code, String status, String bizNo) {
        jdbc.update("INSERT INTO mkt_coupon_instance (id, tenant_id, activity_id, code, member_id, name, coupon_type, "
                        + "threshold_amount, discount_amount, discount_rate, scope_type, scope_id, valid_from, valid_to, status, grant_type) "
                        + "VALUES (?, ?, 1, ?, ?, '充赠券', 'FIXED', 0.00, 5.00, 1.00, 'TENANT', 1, "
                        + "'2026-01-01 00:00:00', '2027-12-31 23:59:59', ?, 'TOPUP')",
                id, TENANT, code, MEMBER, status);
        jdbc.update("INSERT INTO mkt_coupon_grant_log (tenant_id, activity_id, member_id, instance_id, grant_type, biz_no, operator_id) "
                + "VALUES (?, 1, ?, ?, 'TOPUP', ?, 0)", TENANT, MEMBER, id, bizNo);
    }

    @Test
    @DisplayName("全额退款：冲回本金/赠金/赠积分，仅 UNUSED 赠券失效为 EXPIRED（LOCKED/USED 不动），重复 refundNo 幂等")
    void fullRefundReversesAllAndExpiresOnlyUnusedCoupons() {
        balance.set(new BigDecimal("50.00"));
        points.set(50);
        when(memberFeignClient.topupSettlement(TENANT, MEMBER, "PAY-F1"))
                .thenReturn(settlement(true, "30.00", "20.00", 30, "50.00"));
        insertCoupon(7001L, "TPL-7001", "UNUSED", "PAY-F1-C1");
        insertCoupon(7002L, "TPL-7002", "LOCKED", "PAY-F1-C1#2");
        insertCoupon(7003L, "TPL-7003", "USED", "PAY-F1-C1#3");

        MarketingApiDtos.TopupRevokeReq req = revokeReq("PAY-F1", "RF-F1", "30.00", "30.00", true);
        MarketingApiDtos.TopupRevokeResp resp = topupService.revoke(req);
        assertThat(resp.getAlreadyReversed()).isFalse();
        assertThat(resp.getPrincipalReversed()).isEqualByComparingTo("30.00");
        assertThat(resp.getGiftAmountReversed()).isEqualByComparingTo("20.00");
        assertThat(resp.getGiftPointsReversed()).isEqualTo(30);
        assertThat(resp.getRevokedCoupons()).isEqualTo(1);
        assertThat(resp.getBalance()).isEqualByComparingTo("0.00");

        ArgumentCaptor<MemberApiDtos.BalanceReq> bc = ArgumentCaptor.forClass(MemberApiDtos.BalanceReq.class);
        verify(memberFeignClient, times(2)).balanceAdd(bc.capture());
        List<MemberApiDtos.BalanceReq> bals = bc.getAllValues();
        assertThat(bals.get(0).getAmount()).isEqualByComparingTo("-30.00");
        assertThat(bals.get(0).getBizType()).isEqualTo("TOPUP_REVOKE");
        assertThat(bals.get(0).getBizNo()).isEqualTo("RF-F1-P");
        assertThat(bals.get(1).getAmount()).isEqualByComparingTo("-20.00");
        assertThat(bals.get(1).getBizType()).isEqualTo("TOPUP_GIFT_REVOKE");
        assertThat(bals.get(1).getBizNo()).isEqualTo("RF-F1-G");
        ArgumentCaptor<MemberApiDtos.PointsChangeReq> pc = ArgumentCaptor.forClass(MemberApiDtos.PointsChangeReq.class);
        verify(memberFeignClient, times(1)).pointsChange(pc.capture());
        assertThat(pc.getValue().getDelta()).isEqualTo(-30);
        assertThat(pc.getValue().getBizType()).isEqualTo("TOPUP_REVOKE");
        assertThat(pc.getValue().getBizNo()).isEqualTo("RF-F1-PT");
        assertThat(balance.get()).isEqualByComparingTo("0.00");
        assertThat(points.get()).isEqualTo(20);

        assertThat(jdbc.queryForObject("SELECT status FROM mkt_coupon_instance WHERE id = 7001", String.class))
                .isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_coupon_instance WHERE id = 7002", String.class))
                .isEqualTo("LOCKED");
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_coupon_instance WHERE id = 7003", String.class))
                .isEqualTo("USED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_topup_revoke WHERE refund_no = 'RF-F1'", Integer.class))
                .isEqualTo(1);

        // 同 refundNo 重复调用：幂等返回已冲正结果，不再扣减
        MarketingApiDtos.TopupRevokeResp again = topupService.revoke(req);
        assertThat(again.getAlreadyReversed()).isTrue();
        assertThat(again.getPrincipalReversed()).isEqualByComparingTo("30.00");
        assertThat(again.getGiftAmountReversed()).isEqualByComparingTo("20.00");
        assertThat(again.getGiftPointsReversed()).isEqualTo(30);
        assertThat(again.getRevokedCoupons()).isEqualTo(1);
        assertThat(balance.get()).isEqualByComparingTo("0.00");
        verify(memberFeignClient, times(2)).balanceAdd(any());
        verify(memberFeignClient, times(1)).pointsChange(any());
    }

    @Test
    @DisplayName("部分退款按比例向下取整（赠金到分/赠积分到整数），多次部分退后全额退只补差额并回收赠券")
    void partialRefundProratesFloorThenFullRefundTopsUp() {
        balance.set(new BigDecimal("40.00"));
        points.set(50);
        when(memberFeignClient.topupSettlement(TENANT, MEMBER, "PAY-P1"))
                .thenReturn(settlement(true, "30.00", "10.00", 5, "40.00"));
        insertCoupon(7101L, "TPL-7101", "UNUSED", "PAY-P1-C1");

        // 退 10/30：赠金 10*10/30=3.333→3.33，积分 5*10/30=1.666→1，本金 10，赠券不回收
        MarketingApiDtos.TopupRevokeResp first = topupService.revoke(
                revokeReq("PAY-P1", "RF-P1-1", "10.00", "30.00", false));
        assertThat(first.getPrincipalReversed()).isEqualByComparingTo("10.00");
        assertThat(first.getGiftAmountReversed()).isEqualByComparingTo("3.33");
        assertThat(first.getGiftPointsReversed()).isEqualTo(1);
        assertThat(first.getRevokedCoupons()).isZero();
        assertThat(first.getBalance()).isEqualByComparingTo("26.67");
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_coupon_instance WHERE id = 7101", String.class))
                .isEqualTo("UNUSED");

        ArgumentCaptor<MemberApiDtos.BalanceReq> bc = ArgumentCaptor.forClass(MemberApiDtos.BalanceReq.class);
        verify(memberFeignClient, times(2)).balanceAdd(bc.capture());
        assertThat(bc.getAllValues().get(0).getAmount()).isEqualByComparingTo("-10.00");
        assertThat(bc.getAllValues().get(1).getAmount()).isEqualByComparingTo("-3.33");
        ArgumentCaptor<MemberApiDtos.PointsChangeReq> pc = ArgumentCaptor.forClass(MemberApiDtos.PointsChangeReq.class);
        verify(memberFeignClient, times(1)).pointsChange(pc.capture());
        assertThat(pc.getValue().getDelta()).isEqualTo(-1);

        // 再退 20：累计 30 全额退完 → 补扣本金 20、赠金 10-3.33=6.67、积分 5-1=4，UNUSED 赠券失效
        MarketingApiDtos.TopupRevokeResp second = topupService.revoke(
                revokeReq("PAY-P1", "RF-P1-2", "20.00", "30.00", false));
        assertThat(second.getPrincipalReversed()).isEqualByComparingTo("20.00");
        assertThat(second.getGiftAmountReversed()).isEqualByComparingTo("6.67");
        assertThat(second.getGiftPointsReversed()).isEqualTo(4);
        assertThat(second.getRevokedCoupons()).isEqualTo(1);
        assertThat(second.getBalance()).isEqualByComparingTo("0.00");
        assertThat(points.get()).isEqualTo(45);
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_coupon_instance WHERE id = 7101", String.class))
                .isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(principal_reversed),0) FROM mkt_topup_revoke WHERE pay_no = 'PAY-P1'", BigDecimal.class))
                .isEqualByComparingTo("30.00");
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(gift_amount_reversed),0) FROM mkt_topup_revoke WHERE pay_no = 'PAY-P1'", BigDecimal.class))
                .isEqualByComparingTo("10.00");
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(gift_points_reversed),0) FROM mkt_topup_revoke WHERE pay_no = 'PAY-P1'", Integer.class))
                .isEqualTo(5);
    }

    @Test
    @DisplayName("余额不足以冲回本金+应冲赠金（全额或部分）：抛 40001 且不扣余额/不扣积分/不落冲正记录/赠券不变")
    void insufficientBalanceRejectsWithoutSideEffects() {
        // 全额：应冲 30+20=50，余额 25
        balance.set(new BigDecimal("25.00"));
        points.set(50);
        when(memberFeignClient.topupSettlement(TENANT, MEMBER, "PAY-I1"))
                .thenReturn(settlement(true, "30.00", "20.00", 30, "25.00"));
        insertCoupon(7201L, "TPL-7201", "UNUSED", "PAY-I1-C1");
        BizException full = catchThrowableOfType(
                () -> topupService.revoke(revokeReq("PAY-I1", "RF-I1", "30.00", "30.00", true)), BizException.class);
        assertThat(full.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(full.getMessage()).contains("余额不足");
        verify(memberFeignClient, never()).balanceAdd(any());
        verify(memberFeignClient, never()).pointsChange(any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_topup_revoke", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_coupon_instance WHERE id = 7201", String.class))
                .isEqualTo("UNUSED");
        assertThat(balance.get()).isEqualByComparingTo("25.00");

        // 部分：退 10 需 10+3.33=13.33，余额 12
        balance.set(new BigDecimal("12.00"));
        when(memberFeignClient.topupSettlement(TENANT, MEMBER, "PAY-I2"))
                .thenReturn(settlement(true, "30.00", "10.00", 5, "12.00"));
        BizException part = catchThrowableOfType(
                () -> topupService.revoke(revokeReq("PAY-I2", "RF-I2", "10.00", "30.00", false)), BizException.class);
        assertThat(part.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(part.getMessage()).contains("13.33");
        verify(memberFeignClient, never()).balanceAdd(any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_topup_revoke", Integer.class)).isZero();
        assertThat(balance.get()).isEqualByComparingTo("12.00");
    }

    @Test
    @DisplayName("赠积分不足时扣至 0 并记录实际扣减，不阻塞退款成功")
    void insufficientPointsDeductsToZeroAndStillSucceeds() {
        balance.set(new BigDecimal("42.00"));
        points.set(10);
        when(memberFeignClient.topupSettlement(TENANT, MEMBER, "PAY-PT1"))
                .thenReturn(settlement(true, "30.00", "12.00", 30, "42.00"));

        MarketingApiDtos.TopupRevokeResp resp = topupService.revoke(
                revokeReq("PAY-PT1", "RF-PT1", "30.00", "30.00", true));
        assertThat(resp.getPrincipalReversed()).isEqualByComparingTo("30.00");
        assertThat(resp.getGiftAmountReversed()).isEqualByComparingTo("12.00");
        assertThat(resp.getGiftPointsReversed()).isEqualTo(10);
        assertThat(resp.getBalance()).isEqualByComparingTo("0.00");
        assertThat(points.get()).isZero();
        ArgumentCaptor<MemberApiDtos.PointsChangeReq> pc = ArgumentCaptor.forClass(MemberApiDtos.PointsChangeReq.class);
        verify(memberFeignClient, times(1)).pointsChange(pc.capture());
        assertThat(pc.getValue().getDelta()).isEqualTo(-10);
        assertThat(pc.getValue().getBizType()).isEqualTo("TOPUP_REVOKE");
    }

    @Test
    @DisplayName("payNo 无结算记录直接成功（不扣款不报错）；参数校验缺 refundNo/金额非法 40001")
    void noSettlementSucceedsAndValidatesParams() {
        when(memberFeignClient.topupSettlement(TENANT, MEMBER, "PAY-NONE"))
                .thenReturn(settlement(false, "0.00", "0.00", 0, "0.00"));
        MarketingApiDtos.TopupRevokeResp resp = topupService.revoke(
                revokeReq("PAY-NONE", "RF-NONE", "10.00", "10.00", true));
        assertThat(resp.getAlreadyReversed()).isFalse();
        assertThat(resp.getPrincipalReversed()).isEqualByComparingTo("0.00");
        assertThat(resp.getGiftAmountReversed()).isEqualByComparingTo("0.00");
        assertThat(resp.getGiftPointsReversed()).isZero();
        assertThat(resp.getRevokedCoupons()).isZero();
        verify(memberFeignClient, never()).balanceAdd(any());
        verify(memberFeignClient, never()).pointsChange(any());

        BizException noRefundNo = catchThrowableOfType(
                () -> topupService.revoke(revokeReq("PAY-NONE", " ", "10.00", "10.00", false)), BizException.class);
        assertThat(noRefundNo.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException zeroAmount = catchThrowableOfType(
                () -> topupService.revoke(revokeReq("PAY-NONE", "RF-Z", "0.00", "10.00", false)), BizException.class);
        assertThat(zeroAmount.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }
}
