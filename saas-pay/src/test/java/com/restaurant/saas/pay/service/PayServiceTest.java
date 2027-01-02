package com.restaurant.saas.pay.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.pay.dto.PayDtos;
import org.junit.jupiter.api.AfterEach;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 支付服务集成测试：CI 临时 MySQL 实例 + Flyway 落库，远端 Feign（trade / marketing）全部 Mock。
 * 覆盖：建支付单幂等与校验、渠道回调（金额校验 / 成功幂等 / 失败 / 状态冲突 / 充值结算 / 业务失败重放自愈）、
 * 关单幂等、退款累计校验与状态校验、查询数据范围。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_pay?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN", "PAY_MOCK_ENABLED=true"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class PayServiceTest {

    private static final Long TENANT = 1L;

    @Autowired
    private PayService payService;
    @Autowired
    private com.restaurant.saas.pay.controller.FinanceController finance;

    @Test
    void shiftAndReceipts() {
        jdbc.update("DELETE FROM pay_shift");
        finance.open(101);
        assertThat(catchThrowableOfType(()->finance.open(101),BizException.class)).isNotNull();
        String no = newPayment("ORDER","O100","25");
        payService.mockNotify(notifyReq(no,"25",true));
        String top = newPayment("TOPUP","T100","100");
        payService.mockNotify(notifyReq(top,"100",true));
        PayApiDtos.RefundReq req = new PayApiDtos.RefundReq();
        req.setTenantId(TENANT);
        req.setPayNo(no);
        req.setRequestId("shift-a");
        req.setAmount(new BigDecimal("5"));
        payService.refund(req);
        jdbc.update("UPDATE pay_shift SET opened_at=NOW()-INTERVAL 1 DAY");
        jdbc.update("UPDATE pay_payment SET notify_time=NOW()-INTERVAL 1 MINUTE");
        jdbc.update("UPDATE pay_refund SET refunded_time=NOW()-INTERVAL 1 MINUTE");
        String end=java.time.LocalDate.now().plusDays(1).toString();
        String start=java.time.LocalDate.now().minusDays(1).toString();
        assertThat(finance.receipts(ctx("ALL",1L),start,end,null)).hasSize(2);
        assertThat(finance.receipts(ctx("STORE",1L,102L),start,end,null)).isEmpty();
        finance.history(101);
        com.restaurant.saas.pay.controller.FinanceController.Shift r=new com.restaurant.saas.pay.controller.FinanceController.Shift();
        r.id=jdbc.queryForObject("SELECT id FROM pay_shift",Long.class);
        r.counted=new BigDecimal("120");
        finance.close(101,r);
        assertThat(jdbc.queryForObject("SELECT sales+topups-refunds-wallet_net FROM pay_shift",BigDecimal.class)).isEqualByComparingTo("120");
        assertThat(catchThrowableOfType(()->finance.close(101,r),BizException.class)).isNotNull();
        finance.open(101);
        UserContextHolder.set(ctx("STORE",1L,102L));
        assertThat(catchThrowableOfType(()->finance.history(101),BizException.class)).isNotNull();
    }
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private TradeFeignClient tradeFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private OrgFeignClient orgFeignClient;

    private MarketingApiDtos.TopupSettleResp settleResp;

    @BeforeEach
    void setUp() {
        UserContextHolder.set(ctx("ALL", 1L));
        jdbc.update("DELETE FROM pay_notify_log");
        jdbc.update("DELETE FROM pay_refund");
        jdbc.update("DELETE FROM pay_payment");

        TradeApiDtos.PaidResp paid = new TradeApiDtos.PaidResp();
        paid.setChanged(true);
        paid.setStatus("PAID");
        when(tradeFeignClient.orderPaid(any(), any())).thenReturn(paid);

        settleResp = new MarketingApiDtos.TopupSettleResp();
        settleResp.setMemberId(7L);
        settleResp.setAmount(new BigDecimal("100.00"));
        settleResp.setGiftAmount(new BigDecimal("20.00"));
        settleResp.setGiftPoints(200);
        settleResp.setBalance(new BigDecimal("300.00"));
        settleResp.setCouponInstanceIds(Arrays.asList(11L, 12L));
        when(marketingFeignClient.settleTopup(any())).thenReturn(settleResp);

        MarketingApiDtos.TopupRevokeResp revokeResp = new MarketingApiDtos.TopupRevokeResp();
        revokeResp.setMemberId(7L);
        revokeResp.setPrincipalReversed(new BigDecimal("100.00"));
        revokeResp.setGiftAmountReversed(new BigDecimal("20.00"));
        revokeResp.setGiftPointsReversed(200);
        revokeResp.setRevokedCoupons(1);
        revokeResp.setBalance(new BigDecimal("0.00"));
        revokeResp.setAlreadyReversed(false);
        when(marketingFeignClient.revokeTopup(any())).thenReturn(revokeResp);

        // 默认会员 7 存在且启用；范围查询返回 [7]
        MemberApiDtos.MemberBrief m7 = new MemberApiDtos.MemberBrief();
        m7.setId(7L);
        m7.setPhoneMask("138****0007");
        m7.setStatus(1);
        when(memberFeignClient.getMember(eq(7L), eq(TENANT))).thenReturn(m7);
        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), anyInt()))
                .thenReturn(new ArrayList<>(Collections.singletonList(7L)));
        OrgStoreDTO store101 = new OrgStoreDTO();
        store101.setId(101L);
        store101.setTenantId(TENANT);
        store101.setBrandId(1L);
        when(orgFeignClient.getStore(101L)).thenReturn(store101);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    // ===================== 工具 =====================

    private PayApiDtos.PaymentCreateReq createReq(String payNo, String bizType, String bizNo, String amount) {
        PayApiDtos.PaymentCreateReq r = new PayApiDtos.PaymentCreateReq();
        r.setTenantId(TENANT);
        r.setPayNo(payNo);
        r.setBizType(bizType);
        r.setBizNo(bizNo);
        r.setAmount(new BigDecimal(amount));
        r.setStoreId(101L);
        r.setMemberId(7L);
        return r;
    }

    private String newPayment(String bizType, String bizNo, String amount) {
        PayApiDtos.PaymentCreateReq r = createReq("PT-" + System.nanoTime(), bizType, bizNo, amount);
        return payService.createPayment(r).getPayNo();
    }

    private static PayDtos.NotifyReq notifyReq(String payNo, String amount, Boolean success) {
        PayDtos.NotifyReq r = new PayDtos.NotifyReq();
        r.setPayNo(payNo);
        r.setAmount(new BigDecimal(amount));
        r.setSuccess(success);
        r.setPhoneTail("0007");
        return r;
    }

    private String payStatus(String payNo) {
        return jdbc.queryForObject("SELECT status FROM pay_payment WHERE pay_no = ?", String.class, payNo);
    }

    private int logCount(String payNo) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM pay_notify_log WHERE pay_no = ?", Integer.class, payNo);
        return n == null ? 0 : n;
    }

    private static UserContext ctx(String scope, Long userId, Long... storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setDataScope(scope);
        if (storeIds != null) c.setStoreIds(Arrays.asList(storeIds));
        return c;
    }

    @Test
    void walletPaymentAndPartialRefundReplay() {
        String no = newPayment("ORDER","O-WALLET","25.00");
        MemberApiDtos.BalanceResult ok = new MemberApiDtos.BalanceResult();
        ok.setMemberId(7L);
        when(memberFeignClient.balanceAdd(any())).thenReturn(ok);
        UserContext admin = ctx("ALL",1L);
        PayDtos.NotifyReq req = notifyReq(no,"25",true);
        assertThat(catchThrowableOfType(()->payService.balancePay(ctx("STORE",1L,102L),req),BizException.class)).isNotNull();
        assertThat(catchThrowableOfType(()->payService.balancePay(admin,notifyReq(no,"1",true)),BizException.class)).isNotNull();
        req.setPhoneTail("1234");
        assertThat(catchThrowableOfType(()->payService.balancePay(admin,req),BizException.class)).isNotNull();
        req.setPhoneTail("0007");
        when(memberFeignClient.memberIdsByScope(anyLong(),any(),any(),anyInt())).thenReturn(Collections.emptyList());
        assertThat(payService.balancePay(ctx("STORE",1L,101L),req).getChanged()).isTrue();
        assertThat(payService.balancePay(admin,req).getChanged()).isFalse();
        PayApiDtos.RefundReq r = new PayApiDtos.RefundReq();
        r.setTenantId(TENANT);
        r.setPayNo(no);
        r.setRequestId("refund-1");
        r.setAmount(new BigDecimal("5.00"));
        assertThat(payService.refund(r).getRefundNo()).isEqualTo(payService.refund(r).getRefundNo());
        r.setRequestId("refund-2");
        r.setAmount(new BigDecimal("20"));
        payService.refund(r);
        ArgumentCaptor<MemberApiDtos.BalanceReq> cap = ArgumentCaptor.forClass(MemberApiDtos.BalanceReq.class);
        verify(memberFeignClient,times(3)).balanceAdd(cap.capture());
        assertThat(cap.getAllValues().get(0).getAmount()).isEqualByComparingTo("-25");
        assertThat(cap.getAllValues().get(1).getAmount()).isEqualByComparingTo("5");
        assertThat(cap.getAllValues().get(2).getAmount()).isEqualByComparingTo("20");
    }

    @Test
    void walletUnknownResultCannotSwitchChannel() {
        String no = newPayment("ORDER","O-UNKNOWN","18");
        when(memberFeignClient.balanceAdd(any())).thenThrow(new RuntimeException("timeout"));
        assertThat(catchThrowableOfType(()->payService.balancePay(ctx("ALL",1L),notifyReq(no,"18",true)),BizException.class)).isNotNull();
        assertThat(catchThrowableOfType(()->payService.mockPay(TENANT,no,new BigDecimal("18")),BizException.class)).isNotNull();
        assertThat(payStatus(no)).isEqualTo("INIT");
        verify(tradeFeignClient,never()).orderPaid(any(),any());
    }

    @Test
    void walletInsufficientFunds() {
        String no = newPayment("ORDER","O-EMPTY","18");
        when(memberFeignClient.balanceAdd(any())).thenThrow(new BizException(ErrorCode.BAD_REQUEST,"余额不足"));
        assertThat(catchThrowableOfType(()->payService.balancePay(ctx("ALL",1L),notifyReq(no,"18",true)),BizException.class)).isNotNull();
        assertThat(payService.getPayment(ctx("ALL",1L),no).getChannel()).isEqualTo("MOCK");
        assertThat(payStatus(no)).isEqualTo("INIT");
    }

    // ===================== 建支付单 =====================

    @Test
    @DisplayName("建支付单：自动生成 PT 单号；同租户同 payNo 重复建单返回同一单（幂等）")
    void createPaymentAutoNoAndIdempotent() {
        PayApiDtos.PaymentVO first = payService.createPayment(createReq(null, null, "ORD-1", "88.50"));
        assertThat(first.getPayNo()).startsWith("PT").hasSize(20);
        assertThat(first.getBizType()).isEqualTo("ORDER");
        assertThat(first.getStatus()).isEqualTo("INIT");
        assertThat(first.getAmount()).isEqualByComparingTo("88.50");
        assertThat(first.getChannel()).isEqualTo("MOCK");

        String payNo = first.getPayNo();
        PayApiDtos.PaymentVO replay = payService.createPayment(createReq(payNo, "ORDER", "ORD-1", "88.50"));
        assertThat(replay.getId()).isEqualTo(first.getId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_payment WHERE pay_no = ?", Integer.class, payNo))
                .isEqualTo(1);

        // 同 payNo 换租户不冲突，各自独立
        PayApiDtos.PaymentCreateReq other = createReq(payNo, "TOPUP", "ORD-1", "10.00");
        other.setTenantId(2L);
        PayApiDtos.PaymentVO otherVo = payService.createPayment(other);
        assertThat(otherVo.getId()).isNotEqualTo(first.getId());
        assertThat(otherVo.getTenantId()).isEqualTo(2L);
    }

    @Test
    @DisplayName("建支付单校验：缺 tenantId / 非法 bizType / 缺 bizNo / 负金额 / 超长 payNo → 40001")
    void createPaymentValidation() {
        PayApiDtos.PaymentCreateReq noTenant = createReq(null, "ORDER", "ORD-1", "10.00");
        noTenant.setTenantId(null);
        assertThat(catchThrowableOfType(() -> payService.createPayment(noTenant), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        assertThat(catchThrowableOfType(() -> payService.createPayment(createReq(null, "REFUND", "ORD-1", "10.00")),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        assertThat(catchThrowableOfType(() -> payService.createPayment(createReq(null, "ORDER", " ", "10.00")),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        assertThat(catchThrowableOfType(() -> payService.createPayment(createReq(null, "ORDER", "ORD-1", "-1")),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        StringBuilder longNo = new StringBuilder("PT");
        for (int i = 0; i < 40; i++) longNo.append('1');
        assertThat(catchThrowableOfType(() -> payService.createPayment(createReq(longNo.toString(), "ORDER", "ORD-1", "10.00")),
                BizException.class).getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_payment", Integer.class)).isZero();
    }

    // ===================== 渠道回调：订单支付 =====================

    @Test
    @DisplayName("订单回调成功：INIT→SUCCESS、记录 notifyTime、通知 trade.orderPaid、写回调日志")
    void notifyOrderSuccess() {
        String payNo = newPayment("ORDER", "O202612170001", "180.00");

        PayDtos.NotifyVO vo = payService.mockNotify(notifyReq(payNo, "180.00", true));

        assertThat(vo.getStatus()).isEqualTo("SUCCESS");
        assertThat(vo.getChanged()).isTrue();
        assertThat(vo.getBizResult()).isEqualTo("ORDER:PAID");
        assertThat(vo.getOrderPaidChanged()).isTrue();
        assertThat(vo.getNotifyTime()).isNotNull();
        assertThat(payStatus(payNo)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT notify_time FROM pay_payment WHERE pay_no = ?", java.sql.Timestamp.class, payNo))
                .isNotNull();

        ArgumentCaptor<TradeApiDtos.PaidReq> cap = ArgumentCaptor.forClass(TradeApiDtos.PaidReq.class);
        verify(tradeFeignClient, times(1)).orderPaid(eq("O202612170001"), cap.capture());
        assertThat(cap.getValue().getPayNo()).isEqualTo(payNo);
        assertThat(cap.getValue().getAmount()).isEqualByComparingTo("180.00");
        verify(marketingFeignClient, never()).settleTopup(any());

        assertThat(logCount(payNo)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT process_result FROM pay_notify_log WHERE pay_no = ?", String.class, payNo))
                .isEqualTo("ORDER:PAID");
        assertThat(jdbc.queryForObject("SELECT verified FROM pay_notify_log WHERE pay_no = ?", Integer.class, payNo))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT raw_body FROM pay_notify_log WHERE pay_no = ?", String.class, payNo))
                .contains(payNo);
    }

    @Test
    @DisplayName("订单回调重复成功：幂等不重复改状态（changed=false），仍重推 trade.orderPaid 保证业务侧补偿")
    void notifyOrderRepeatIsIdempotent() {
        String payNo = newPayment("ORDER", "O202612170002", "50.00");

        PayDtos.NotifyVO first = payService.mockNotify(notifyReq(payNo, "50.00", true));
        PayDtos.NotifyVO second = payService.mockNotify(notifyReq(payNo, "50.00", true));

        assertThat(first.getChanged()).isTrue();
        assertThat(second.getChanged()).isFalse();
        assertThat(second.getStatus()).isEqualTo("SUCCESS");
        assertThat(second.getBizResult()).isEqualTo("ORDER:PAID");
        assertThat(payStatus(payNo)).isEqualTo("SUCCESS");
        verify(tradeFeignClient, times(2)).orderPaid(eq("O202612170002"), any());
        assertThat(logCount(payNo)).isEqualTo(2);
    }

    @Test
    @DisplayName("回调金额不一致：40903，状态保持 INIT，不通知业务，写 ERROR 日志")
    void notifyAmountMismatch() {
        String payNo = newPayment("ORDER", "O202612170003", "100.00");

        BizException ex = catchThrowableOfType(() -> payService.mockNotify(notifyReq(payNo, "99.99", true)), BizException.class);

        assertThat(ex.getCode()).isEqualTo(ErrorCode.PAY_AMOUNT_MISMATCH.getCode());
        assertThat(ex.getMessage()).contains("99.99").contains("100.00");
        assertThat(payStatus(payNo)).isEqualTo("INIT");
        verify(tradeFeignClient, never()).orderPaid(any(), any());
        assertThat(logCount(payNo)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT process_result FROM pay_notify_log WHERE pay_no = ?", String.class, payNo))
                .startsWith("ERROR:");
    }

    @Test
    @DisplayName("回调失败（success=false）：INIT→FAILED，重复失败 changed=false（FAILED_IDEMPOTENT），不通知业务")
    void notifyFailureThenRepeat() {
        String payNo = newPayment("ORDER", "O202612170004", "60.00");

        PayDtos.NotifyVO first = payService.mockNotify(notifyReq(payNo, "60.00", false));
        assertThat(first.getStatus()).isEqualTo("FAILED");
        assertThat(first.getChanged()).isTrue();
        assertThat(first.getBizResult()).isEqualTo("FAILED");
        assertThat(payStatus(payNo)).isEqualTo("FAILED");

        PayDtos.NotifyVO second = payService.mockNotify(notifyReq(payNo, "60.00", false));
        assertThat(second.getStatus()).isEqualTo("FAILED");
        assertThat(second.getChanged()).isFalse();
        assertThat(second.getBizResult()).isEqualTo("FAILED_IDEMPOTENT");

        verify(tradeFeignClient, never()).orderPaid(any(), any());
        assertThat(logCount(payNo)).isEqualTo(2);
    }

    @Test
    @DisplayName("已支付成功后再收到失败回调：40904 状态已变化，状态仍为 SUCCESS")
    void notifyFailureAfterSuccessRejected() {
        String payNo = newPayment("ORDER", "O202612170005", "30.00");
        payService.mockNotify(notifyReq(payNo, "30.00", true));

        BizException ex = catchThrowableOfType(() -> payService.mockNotify(notifyReq(payNo, "30.00", false)), BizException.class);

        assertThat(ex.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(ex.getMessage()).contains("SUCCESS");
        assertThat(payStatus(payNo)).isEqualTo("SUCCESS");
        verify(tradeFeignClient, times(1)).orderPaid(any(), any());
    }

    @Test
    @DisplayName("已关闭的支付单再回调成功：40904 不可支付")
    void notifySuccessAfterClosedRejected() {
        String payNo = newPayment("ORDER", "O202612170006", "40.00");
        PayApiDtos.PaymentCreateReq closeReq = createReq(payNo, "ORDER", "O202612170006", "40.00");
        payService.closePayment(payNo, closeReq);

        BizException ex = catchThrowableOfType(() -> payService.mockNotify(notifyReq(payNo, "40.00", true)), BizException.class);

        assertThat(ex.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(ex.getMessage()).contains("CLOSED");
        assertThat(payStatus(payNo)).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("充值回调成功：调 marketing.topup/settle 并回填赠送金额/积分/余额/券实例")
    void notifyTopupSuccess() {
        String payNo = newPayment("TOPUP", "TOPUP-1", "100.00");

        PayDtos.NotifyVO vo = payService.mockNotify(notifyReq(payNo, "100.00", true));

        assertThat(vo.getStatus()).isEqualTo("SUCCESS");
        assertThat(vo.getBizType()).isEqualTo("TOPUP");
        assertThat(vo.getChanged()).isTrue();
        assertThat(vo.getGiftAmount()).isEqualByComparingTo("20.00");
        assertThat(vo.getGiftPoints()).isEqualTo(200);
        assertThat(vo.getBalance()).isEqualByComparingTo("300.00");
        assertThat(vo.getCouponInstanceIds()).containsExactly(11L, 12L);
        assertThat(vo.getBizResult()).isEqualTo("TOPUP:gift=20.00,points=200");

        ArgumentCaptor<MarketingApiDtos.TopupSettleReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.TopupSettleReq.class);
        verify(marketingFeignClient, times(1)).settleTopup(cap.capture());
        MarketingApiDtos.TopupSettleReq req = cap.getValue();
        assertThat(req.getTenantId()).isEqualTo(TENANT);
        assertThat(req.getMemberId()).isEqualTo(7L);
        assertThat(req.getPayNo()).isEqualTo(payNo);
        assertThat(req.getAmount()).isEqualByComparingTo("100.00");
        assertThat(req.getStoreId()).isEqualTo(101L);
        assertThat(req.getBrandId()).isEqualTo(0L);
        verify(tradeFeignClient, never()).orderPaid(any(), any());
        assertThat(logCount(payNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("回调业务通知失败：异常归一（40904 原样 / 未知异常 50301），写 ERROR 日志；同回调重放可自愈")
    void notifyBizFailureRecordedAndReplayHeals() {
        String payNo = newPayment("ORDER", "O202612170007", "70.00");
        when(tradeFeignClient.orderPaid(any(), any()))
                .thenThrow(new BizException(ErrorCode.STATE_CHANGED, "订单状态不可支付"))
                .thenReturn(paidResp());

        BizException ex = catchThrowableOfType(() -> payService.mockNotify(notifyReq(payNo, "70.00", true)), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(ex.getMessage()).isEqualTo("订单状态不可支付");
        // 模拟渠道已完成扣款：支付单仍为 SUCCESS
        assertThat(payStatus(payNo)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT process_result FROM pay_notify_log WHERE pay_no = ?", String.class, payNo))
                .isEqualTo("ERROR:订单状态不可支付");

        // 渠道重放回调：不再改状态，重推业务成功
        PayDtos.NotifyVO replay = payService.mockNotify(notifyReq(payNo, "70.00", true));
        assertThat(replay.getStatus()).isEqualTo("SUCCESS");
        assertThat(replay.getChanged()).isFalse();
        assertThat(replay.getBizResult()).isEqualTo("ORDER:PAID");
        assertThat(logCount(payNo)).isEqualTo(2);
    }

    @Test
    @DisplayName("回调业务通知抛未知异常：归一为 50301 并写 ERROR 日志")
    void notifyUnknownBizErrorNormalized() {
        String payNo = newPayment("ORDER", "O202612170008", "20.00");
        when(tradeFeignClient.orderPaid(any(), any())).thenThrow(new RuntimeException("connection refused"));

        BizException ex = catchThrowableOfType(() -> payService.mockNotify(notifyReq(payNo, "20.00", true)), BizException.class);

        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        assertThat(jdbc.queryForObject("SELECT process_result FROM pay_notify_log WHERE pay_no = ?", String.class, payNo))
                .startsWith("ERROR:");
    }

    private static TradeApiDtos.PaidResp paidResp() {
        TradeApiDtos.PaidResp paid = new TradeApiDtos.PaidResp();
        paid.setChanged(true);
        paid.setStatus("PAID");
        return paid;
    }

    @Test
    @DisplayName("回调鉴权：未登录 40101；跨租户 40401；门店范围不匹配 40301；同门店范围可回调")
    void notifyRequiresLoginAndScope() {
        String payNo = newPayment("ORDER", "O202612170099", "25.00");
        PayDtos.NotifyReq req = notifyReq(payNo, "25.00", true);

        UserContextHolder.clear();
        assertThat(catchThrowableOfType(() -> payService.mockNotify(req), BizException.class).getCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        assertThat(payStatus(payNo)).isEqualTo("INIT");

        UserContext otherTenant = ctx("ALL", 1L);
        otherTenant.setTenantId(2L);
        UserContextHolder.set(otherTenant);
        assertThat(catchThrowableOfType(() -> payService.mockNotify(req), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(payStatus(payNo)).isEqualTo("INIT");

        UserContextHolder.set(ctx("STORE", 1L, 102L));
        assertThat(catchThrowableOfType(() -> payService.mockNotify(req), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(payStatus(payNo)).isEqualTo("INIT");

        UserContextHolder.set(ctx("STORE", 1L, 101L));
        PayDtos.NotifyVO ok = payService.mockNotify(req);
        assertThat(ok.getStatus()).isEqualTo("SUCCESS");
        assertThat(ok.getChanged()).isTrue();
    }

    @Test
    @DisplayName("回调参数与支付单不存在：缺 payNo/amount → 40001；单号不存在 → 40401")
    void notifyValidationAndNotFound() {
        assertThat(catchThrowableOfType(() -> payService.mockNotify(null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        PayDtos.NotifyReq noAmount = notifyReq("PT-XYZ", "1.00", true);
        noAmount.setAmount(null);
        assertThat(catchThrowableOfType(() -> payService.mockNotify(noAmount), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        BizException notFound = catchThrowableOfType(
                () -> payService.mockNotify(notifyReq("PT-NOT-EXIST", "1.00", true)), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("C 端内部模拟支付 mockPay：无需后台登录态，按租户+单号+金额走成功回调；参数缺失 40001、金额不符 40903、单号不存在 40401")
    void mockPayInternalForCEnd() {
        String payNo = newPayment("ORDER", "O202612170021", "88.00");
        UserContextHolder.clear();

        PayApiDtos.PaymentVO vo = payService.mockPay(TENANT, payNo, new BigDecimal("88.00"));
        assertThat(vo.getStatus()).isEqualTo("SUCCESS");
        verify(tradeFeignClient, times(1)).orderPaid(eq("O202612170021"), any());
        assertThat(payStatus(payNo)).isEqualTo("SUCCESS");
        assertThat(logCount(payNo)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT process_result FROM pay_notify_log WHERE pay_no = ?", String.class, payNo))
                .isEqualTo("ORDER:PAID");

        assertThat(catchThrowableOfType(() -> payService.mockPay(null, payNo, new BigDecimal("88.00")), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> payService.mockPay(TENANT, " ", new BigDecimal("88.00")), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> payService.mockPay(TENANT, payNo, null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        String payNo2 = newPayment("ORDER", "O202612170022", "66.00");
        assertThat(catchThrowableOfType(() -> payService.mockPay(TENANT, payNo2, new BigDecimal("1.00")), BizException.class).getCode())
                .isEqualTo(ErrorCode.PAY_AMOUNT_MISMATCH.getCode());
        verify(tradeFeignClient, never()).orderPaid(eq("O202612170022"), any());

        assertThat(catchThrowableOfType(() -> payService.mockPay(TENANT, "PT-NONE", new BigDecimal("1.00")), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ===================== 关单 =====================

    @Test
    @DisplayName("关支付单：INIT→CLOSED；重复关单幂等；已 SUCCESS 原样返回不抛错；缺 tenantId → 40001")
    void closePaymentStates() {
        PayApiDtos.PaymentCreateReq earlyClose = createReq("PT-LATE", "ORDER", "O-LATE", "15.00");
        earlyClose.setOrderClosed(true);
        assertThat(payService.closePayment("PT-LATE", earlyClose).getStatus()).isEqualTo("CLOSED");
        assertThat(payService.createPayment(createReq("PT-LATE", "ORDER", "O-LATE", "15.00")).getStatus())
                .isEqualTo("CLOSED");

        String payNo = newPayment("ORDER", "O202612170009", "15.00");
        PayApiDtos.PaymentCreateReq closeReq = createReq(payNo, "ORDER", "O202612170009", "15.00");

        PayApiDtos.PaymentVO closed = payService.closePayment(payNo, closeReq);
        assertThat(closed.getStatus()).isEqualTo("CLOSED");
        assertThat(payService.closePayment(payNo, closeReq).getStatus()).isEqualTo("CLOSED");

        String paidNo = newPayment("ORDER", "O202612170010", "16.00");
        payService.mockNotify(notifyReq(paidNo, "16.00", true));
        PayApiDtos.PaymentVO stillPaid = payService.closePayment(paidNo, createReq(paidNo, "ORDER", "O202612170010", "16.00"));
        assertThat(stillPaid.getStatus()).isEqualTo("SUCCESS");

        PayApiDtos.PaymentCreateReq noTenant = createReq(payNo, "ORDER", "O202612170009", "15.00");
        noTenant.setTenantId(null);
        assertThat(catchThrowableOfType(() -> payService.closePayment(payNo, noTenant), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        BizException notFound = catchThrowableOfType(() -> payService.closePayment("PT-NONE", closeReq), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ===================== 退款 =====================

    @Test
    @DisplayName("退款：未传金额默认全额；分次部分退款累计不超支付金额；超退 40001；退款单落库 SUCCESS")
    void refundPartialAccumulateAndOverRefundRejected() {
        String payNo = newPayment("ORDER", "O202612170011", "100.00");
        payService.mockNotify(notifyReq(payNo, "100.00", true));

        PayApiDtos.RefundReq r1 = new PayApiDtos.RefundReq();
        r1.setTenantId(TENANT);
        r1.setPayNo(payNo);
        r1.setAmount(new BigDecimal("30.00"));
        r1.setReason("少上一道菜");
        PayApiDtos.RefundVO first = payService.refund(r1);
        assertThat(first.getStatus()).isEqualTo("SUCCESS");
        assertThat(first.getRefundNo()).startsWith("R").hasSize(19);
        assertThat(first.getAmount()).isEqualByComparingTo("30.00");

        PayApiDtos.RefundReq r2 = new PayApiDtos.RefundReq();
        r2.setTenantId(TENANT);
        r2.setPayNo(payNo);
        r2.setAmount(new BigDecimal("20.50"));
        payService.refund(r2);

        PayApiDtos.RefundReq over = new PayApiDtos.RefundReq();
        over.setTenantId(TENANT);
        over.setPayNo(payNo);
        over.setAmount(new BigDecimal("50.00"));
        BizException ex = catchThrowableOfType(() -> payService.refund(over), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex.getMessage()).contains("49.50");

        // 剩余 49.50 可退：不传金额默认退剩余？不，默认按支付金额全额 → 会超；显式传 49.50 成功
        PayApiDtos.RefundReq rest = new PayApiDtos.RefundReq();
        rest.setTenantId(TENANT);
        rest.setPayNo(payNo);
        rest.setAmount(new BigDecimal("49.50"));
        assertThat(payService.refund(rest).getAmount()).isEqualByComparingTo("49.50");

        // 默认金额（不传）= 支付金额 100 → 已全额退完后再退必然超
        PayApiDtos.RefundReq fullAgain = new PayApiDtos.RefundReq();
        fullAgain.setTenantId(TENANT);
        fullAgain.setPayNo(payNo);
        assertThat(catchThrowableOfType(() -> payService.refund(fullAgain), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = ? AND status = 'SUCCESS'",
                Integer.class, payNo)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT refunded_time FROM pay_refund WHERE pay_no = ? AND status = 'SUCCESS' LIMIT 1",
                java.sql.Timestamp.class, payNo)).isNotNull();
    }

    @Test
    @DisplayName("退款默认金额=支付金额全额退；未支付单退款 40904；金额非正 40001；参数缺失 40001；单不存在 40401")
    void refundFullAndValidation() {
        String payNo = newPayment("ORDER", "O202612170012", "80.00");
        // 未支付
        PayApiDtos.RefundReq unpaid = new PayApiDtos.RefundReq();
        unpaid.setTenantId(TENANT);
        unpaid.setPayNo(payNo);
        assertThat(catchThrowableOfType(() -> payService.refund(unpaid), BizException.class).getCode())
                .isEqualTo(ErrorCode.STATE_CHANGED.getCode());

        payService.mockNotify(notifyReq(payNo, "80.00", true));

        PayApiDtos.RefundReq zero = new PayApiDtos.RefundReq();
        zero.setTenantId(TENANT);
        zero.setPayNo(payNo);
        zero.setAmount(BigDecimal.ZERO);
        assertThat(catchThrowableOfType(() -> payService.refund(zero), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        PayApiDtos.RefundReq noPayNo = new PayApiDtos.RefundReq();
        noPayNo.setTenantId(TENANT);
        assertThat(catchThrowableOfType(() -> payService.refund(noPayNo), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        PayApiDtos.RefundReq notFound = new PayApiDtos.RefundReq();
        notFound.setTenantId(TENANT);
        notFound.setPayNo("PT-NONE");
        assertThat(catchThrowableOfType(() -> payService.refund(notFound), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());

        PayApiDtos.RefundReq full = new PayApiDtos.RefundReq();
        full.setTenantId(TENANT);
        full.setPayNo(payNo);
        PayApiDtos.RefundVO vo = payService.refund(full);
        assertThat(vo.getAmount()).isEqualByComparingTo("80.00");
        assertThat(jdbc.queryForObject("SELECT biz_no FROM pay_refund WHERE refund_no = ?", String.class, vo.getRefundNo()))
                .isEqualTo("O202612170012");
    }

    // ===================== 查询与数据范围 =====================

    @Test
    @DisplayName("查询支付单：ALL 任意；STORE 仅本门店；会员仅本人；越权 40301；不存在 40401")
    void getPaymentAccessControl() {
        PayApiDtos.PaymentCreateReq r = createReq("PT-ACCESS-1", "ORDER", "O-ACCESS", "12.00");
        r.setMemberId(7L);
        r.setStoreId(101L);
        payService.createPayment(r);

        assertThat(payService.getPayment(ctx("ALL", 1L), "PT-ACCESS-1").getPayNo()).isEqualTo("PT-ACCESS-1");
        UserContext brand = ctx("BRAND", 1L);
        brand.setBrandId(1L);
        assertThat(payService.getPayment(brand, "PT-ACCESS-1").getPayNo()).isEqualTo("PT-ACCESS-1");
        brand.setBrandId(2L);
        assertThat(catchThrowableOfType(() -> payService.getPayment(brand, "PT-ACCESS-1"), BizException.class)
                .getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(payService.getPayment(ctx("STORE", 1L, 101L), "PT-ACCESS-1").getPayNo()).isEqualTo("PT-ACCESS-1");

        BizException storeDenied = catchThrowableOfType(
                () -> payService.getPayment(ctx("STORE", 1L, 102L), "PT-ACCESS-1"), BizException.class);
        assertThat(storeDenied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        BizException memberDenied = catchThrowableOfType(
                () -> payService.getPayment(ctx("MEMBER", 8L), "PT-ACCESS-1"), BizException.class);
        assertThat(memberDenied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // 会员本人可查
        assertThat(payService.getPayment(ctx("MEMBER", 7L), "PT-ACCESS-1").getPayNo()).isEqualTo("PT-ACCESS-1");

        BizException notFound = catchThrowableOfType(
                () -> payService.getPayment(ctx("ALL", 1L), "PT-NOT-EXIST"), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        assertThat(catchThrowableOfType(() -> payService.getPayment(ctx("ALL", 1L), " "), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 其他租户不可见
        UserContext otherTenant = ctx("ALL", 1L);
        otherTenant.setTenantId(2L);
        assertThat(catchThrowableOfType(() -> payService.getPayment(otherTenant, "PT-ACCESS-1"), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("对外退款按数据范围校验→跨店 40301 且不落退款单；ORDER 支付单禁止绕过订单状态机（40001）")
    void externalRefundScopeAndOrderGuard() {
        // 102 店订单支付单
        PayApiDtos.PaymentCreateReq r = createReq("PT-REF-SCOPE", "ORDER", "O-REF-SCOPE", "50.00");
        r.setStoreId(102L);
        payService.createPayment(r);
        payService.mockNotify(notifyReq("PT-REF-SCOPE", "50.00", true));

        PayApiDtos.RefundReq req = new PayApiDtos.RefundReq();
        req.setPayNo("PT-REF-SCOPE");
        req.setAmount(new BigDecimal("1.00"));
        // 101 店账号越权退款 102 店支付单 → 40301，pay_refund 无新增
        BizException forbidden = catchThrowableOfType(
                () -> payService.refund(ctx("STORE", 3L, 101L), req), BizException.class);
        assertThat(forbidden.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = 'PT-REF-SCOPE'", Integer.class)).isZero();

        // 连锁管理员对 ORDER 支付单直接退款 → 40001 指引走订单退款编排
        BizException orderGuard = catchThrowableOfType(
                () -> payService.refund(ctx("ALL", 1L), req), BizException.class);
        assertThat(orderGuard.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(orderGuard.getMessage()).contains("/api/trade/orders/{orderNo}/refund");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = 'PT-REF-SCOPE'", Integer.class)).isZero();

        // 本店账号对 ORDER 支付单同样不可绕过状态机
        BizException ownStoreOrder = catchThrowableOfType(
                () -> payService.refund(ctx("STORE", 3L, 102L), req), BizException.class);
        assertThat(ownStoreOrder.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 充值类（TOPUP）保留对外退款：本店可退、跨店 40301
        PayApiDtos.PaymentCreateReq topup = createReq("PT-REF-TOPUP", "TOPUP", "T-REF-TOPUP", "20.00");
        topup.setStoreId(102L);
        payService.createPayment(topup);
        payService.mockNotify(notifyReq("PT-REF-TOPUP", "20.00", true));
        PayApiDtos.RefundReq tr = new PayApiDtos.RefundReq();
        tr.setPayNo("PT-REF-TOPUP");
        tr.setAmount(new BigDecimal("5.00"));
        BizException crossTopup = catchThrowableOfType(
                () -> payService.refund(ctx("STORE", 3L, 101L), tr), BizException.class);
        assertThat(crossTopup.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        PayApiDtos.RefundVO ok = payService.refund(ctx("STORE", 3L, 102L), tr);
        assertThat(ok.getStatus()).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = 'PT-REF-TOPUP' AND status = 'SUCCESS'",
                Integer.class)).isEqualTo(1);
    }

    // ===================== 充值退款冲正 =====================

    private PayApiDtos.RefundReq refundReq(String payNo, String amount) {
        PayApiDtos.RefundReq r = new PayApiDtos.RefundReq();
        r.setTenantId(TENANT);
        r.setPayNo(payNo);
        r.setAmount(amount == null ? null : new BigDecimal(amount));
        r.setReason("充值退款");
        return r;
    }

    @Test
    @DisplayName("充值退款：先调 marketing.topup/revoke 冲正再置退款单 SUCCESS，请求字段完整且全额标记正确")
    void topupRefundRevokesBeforeSuccess() {
        String payNo = newPayment("TOPUP", "TOPUP-REV-1", "30.00");
        payService.mockNotify(notifyReq(payNo, "30.00", true));

        PayApiDtos.RefundVO full = payService.refund(refundReq(payNo, "30.00"));
        assertThat(full.getStatus()).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT status FROM pay_refund WHERE refund_no = ?", String.class, full.getRefundNo()))
                .isEqualTo("SUCCESS");

        ArgumentCaptor<MarketingApiDtos.TopupRevokeReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.TopupRevokeReq.class);
        verify(marketingFeignClient, times(1)).revokeTopup(cap.capture());
        MarketingApiDtos.TopupRevokeReq vr = cap.getValue();
        assertThat(vr.getTenantId()).isEqualTo(TENANT);
        assertThat(vr.getMemberId()).isEqualTo(7L);
        assertThat(vr.getPayNo()).isEqualTo(payNo);
        assertThat(vr.getRefundNo()).isEqualTo(full.getRefundNo());
        assertThat(vr.getRefundAmount()).isEqualByComparingTo("30.00");
        assertThat(vr.getPayAmount()).isEqualByComparingTo("30.00");
        assertThat(vr.getFullRefund()).isTrue();

        // 订单退款不触发充值冲正
        String orderPay = newPayment("ORDER", "O-REV-ORDER", "20.00");
        payService.mockNotify(notifyReq(orderPay, "20.00", true));
        payService.refund(refundReq(orderPay, "5.00"));
        verify(marketingFeignClient, times(1)).revokeTopup(any());
    }

    @Test
    @DisplayName("充值退款部分退：fullRefund=false；明确拒绝后退款单置 FAILED、不计入已退金额，重试成功")
    void topupRefundRejectedReleasesLimit() {
        String payNo = newPayment("TOPUP", "TOPUP-REV-2", "50.00");
        payService.mockNotify(notifyReq(payNo, "50.00", true));

        when(marketingFeignClient.revokeTopup(any())).thenThrow(new BizException(ErrorCode.BAD_REQUEST, "余额不足以冲回充值本金与赠金"));
        BizException ex = catchThrowableOfType(() -> payService.refund(refundReq(payNo, "20.00")), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex.getMessage()).contains("余额不足");
        assertThat(jdbc.queryForObject("SELECT status FROM pay_refund WHERE pay_no = ?", String.class, payNo)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = ? AND status = 'SUCCESS'", Integer.class, payNo))
                .isZero();

        // 冲正失败不计入已退金额：可退仍为 50.00；恢复后重试同一金额成功
        MarketingApiDtos.TopupRevokeResp ok = new MarketingApiDtos.TopupRevokeResp();
        ok.setMemberId(7L);
        ok.setPrincipalReversed(new BigDecimal("20.00"));
        ok.setBalance(new BigDecimal("30.00"));
        doReturn(ok).when(marketingFeignClient).revokeTopup(any());
        PayApiDtos.RefundVO retry = payService.refund(refundReq(payNo, "20.00"));
        assertThat(retry.getStatus()).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = ? AND status = 'SUCCESS'", Integer.class, payNo))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = ? AND status = 'FAILED'", Integer.class, payNo))
                .isEqualTo(1);

        // 再退 20：已成功退 20，剩余 30，累计退 40 仍未全额，成功且不回收赠券
        PayApiDtos.RefundVO third = payService.refund(refundReq(payNo, "20.00"));
        assertThat(third.getStatus()).isEqualTo("SUCCESS");
        ArgumentCaptor<MarketingApiDtos.TopupRevokeReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.TopupRevokeReq.class);
        verify(marketingFeignClient, times(3)).revokeTopup(cap.capture());
        assertThat(cap.getValue().getFullRefund()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_refund WHERE pay_no = ? AND status = 'SUCCESS'", Integer.class, payNo))
                .isEqualTo(2);

        // 再退 20 超可退（剩余 10）→ 40001 且不调冲正
        BizException over = catchThrowableOfType(() -> payService.refund(refundReq(payNo, "20.00")), BizException.class);
        assertThat(over.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(over.getMessage()).contains("10.00");
        verify(marketingFeignClient, times(3)).revokeTopup(any());
    }

    // ===================== 充值创建校验与回调状态机 =====================

    private PayApiDtos.PaymentCreateReq topupReq(String payNo, String amount, Long storeId, Long memberId) {
        PayApiDtos.PaymentCreateReq r = new PayApiDtos.PaymentCreateReq();
        r.setPayNo(payNo);
        r.setBizType("TOPUP");
        r.setBizNo("BIZ-" + payNo);
        r.setAmount(new BigDecimal(amount));
        r.setStoreId(storeId);
        r.setMemberId(memberId);
        return r;
    }

    @Test
    @DisplayName("建充值单校验会员存在/启用与数据范围、门店范围；本店正常；ALL/BRAND 受控；不落越权支付单")
    void topupCreateValidationAndScope() {
        UserContext store101 = ctx("STORE", 3L, 101L);

        // 1) 不存在会员 999999 → 40401，不落支付单
        when(memberFeignClient.getMember(999999L, 1L)).thenReturn(null);
        BizException nf = catchThrowableOfType(
                () -> payService.createTopupPayment(store101, topupReq("PT-D21-MISS", "10.00", 101L, 999999L)),
                BizException.class);
        assertThat(nf.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(nf.getMessage()).contains("会员不存在");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_payment WHERE pay_no = 'PT-D21-MISS'", Integer.class))
                .isZero();

        // 2) 停用会员 → 40001
        MemberApiDtos.MemberBrief disabled = new MemberApiDtos.MemberBrief();
        disabled.setId(8L);
        disabled.setStatus(0);
        when(memberFeignClient.getMember(8L, 1L)).thenReturn(disabled);
        BizException dis = catchThrowableOfType(
                () -> payService.createTopupPayment(store101, topupReq("PT-D21-DIS", "10.00", 101L, 8L)), BizException.class);
        assertThat(dis.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(dis.getMessage()).contains("停用");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_payment WHERE pay_no = 'PT-D21-DIS'", Integer.class))
                .isZero();

        // 3) 跨店会员 1002（存在启用，但不在 101 店范围）→ 40301
        MemberApiDtos.MemberBrief m1002 = new MemberApiDtos.MemberBrief();
        m1002.setId(1002L);
        m1002.setStatus(1);
        when(memberFeignClient.getMember(1002L, 1L)).thenReturn(m1002);
        BizException crossMember = catchThrowableOfType(
                () -> payService.createTopupPayment(store101, topupReq("PT-D21-CROSSM", "20.00", 101L, 1002L)),
                BizException.class);
        assertThat(crossMember.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(crossMember.getMessage()).contains("会员超出数据范围");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_payment WHERE pay_no = 'PT-D21-CROSSM'", Integer.class))
                .isZero();

        // 4) 跨店 storeId 102 → 40301，不落支付单
        BizException crossStore = catchThrowableOfType(
                () -> payService.createTopupPayment(store101, topupReq("PT-D21-CROSSS", "30.00", 102L, 7L)),
                BizException.class);
        assertThat(crossStore.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(crossStore.getMessage()).contains("门店超出数据范围");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pay_payment WHERE pay_no = 'PT-D21-CROSSS'", Integer.class))
                .isZero();

        // 5) 本店会员 + 本店门店 → 成功 INIT；同 payNo 重放幂等
        PayApiDtos.PaymentVO own = payService.createTopupPayment(store101, topupReq("PT-D21-OK", "20.00", 101L, 7L));
        assertThat(own.getStatus()).isEqualTo("INIT");
        assertThat(own.getStoreId()).isEqualTo(101L);
        assertThat(own.getMemberId()).isEqualTo(7L);
        assertThat(payService.createTopupPayment(store101, topupReq("PT-D21-OK", "20.00", 101L, 7L)).getId())
                .isEqualTo(own.getId());

        // 6) ALL 不限门店/会员范围（可为 102 店与 1002 建单）
        PayApiDtos.PaymentVO allVo = payService.createTopupPayment(ctx("ALL", 1L),
                topupReq("PT-D21-ALL", "20.00", 102L, 1002L));
        assertThat(allVo.getStatus()).isEqualTo("INIT");
        assertThat(allVo.getStoreId()).isEqualTo(102L);

        // 7) BRAND：门店非本品牌 → 40301；本品牌门店 + 本品牌会员 → 成功
        UserContext brand = ctx("BRAND", 2L);
        brand.setBrandId(1L);
        OrgStoreDTO otherBrandStore = new OrgStoreDTO();
        otherBrandStore.setId(103L);
        otherBrandStore.setTenantId(1L);
        otherBrandStore.setBrandId(2L);
        when(orgFeignClient.getStore(103L)).thenReturn(otherBrandStore);
        BizException brandDenied = catchThrowableOfType(
                () -> payService.createTopupPayment(brand, topupReq("PT-D21-BRANDX", "10.00", 103L, 7L)),
                BizException.class);
        assertThat(brandDenied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(brandDenied.getMessage()).contains("门店超出数据范围");
        when(memberFeignClient.memberIdsByScope(eq(1L), eq(1L), any(), anyInt()))
                .thenReturn(new ArrayList<>(Arrays.asList(7L, 1002L)));
        PayApiDtos.PaymentVO brandOk = payService.createTopupPayment(brand,
                topupReq("PT-D21-BRAND", "10.00", 101L, 1002L));
        assertThat(brandOk.getStatus()).isEqualTo("INIT");
    }

    @Test
    @DisplayName("充值结算失败回置 INIT 并清 notify_time（不悬停 SUCCESS），重放回调成功入账且幂等")
    void topupSettleFailureRevertsAndRetryHeals() {
        String payNo = newPayment("TOPUP", "TOPUP-D21-SETTLE", "100.00");
        doThrow(new BizException(ErrorCode.SERVICE_BUSY, "营销服务不可用"))
                .doReturn(settleResp)
                .when(marketingFeignClient).settleTopup(any());

        BizException ex = catchThrowableOfType(
                () -> payService.mockNotify(notifyReq(payNo, "100.00", true)), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        // 结算失败：支付单回置 INIT，notify_time 清空，不出现 SUCCESS 悬挂
        assertThat(payStatus(payNo)).isEqualTo("INIT");
        assertThat(jdbc.queryForObject("SELECT notify_time FROM pay_payment WHERE pay_no = ?",
                java.sql.Timestamp.class, payNo)).isNull();
        assertThat(jdbc.queryForObject("SELECT process_result FROM pay_notify_log WHERE pay_no = ?", String.class, payNo))
                .isEqualTo("ERROR:营销服务不可用");

        // 重放回调：重新置 SUCCESS 并完成结算，赠金/积分/余额正确回填
        PayDtos.NotifyVO replay = payService.mockNotify(notifyReq(payNo, "100.00", true));
        assertThat(replay.getStatus()).isEqualTo("SUCCESS");
        assertThat(replay.getChanged()).isTrue();
        assertThat(replay.getGiftAmount()).isEqualByComparingTo("20.00");
        assertThat(replay.getGiftPoints()).isEqualTo(200);
        assertThat(replay.getBalance()).isEqualByComparingTo("300.00");
        assertThat(replay.getBizResult()).isEqualTo("TOPUP:gift=20.00,points=200");
        assertThat(payStatus(payNo)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT notify_time FROM pay_payment WHERE pay_no = ?",
                java.sql.Timestamp.class, payNo)).isNotNull();

        // 再次回调：状态幂等（changed=false），仍幂等重推结算
        PayDtos.NotifyVO again = payService.mockNotify(notifyReq(payNo, "100.00", true));
        assertThat(again.getStatus()).isEqualTo("SUCCESS");
        assertThat(again.getChanged()).isFalse();
        assertThat(again.getBizResult()).isEqualTo("TOPUP:gift=20.00,points=200");
        verify(marketingFeignClient, times(3)).settleTopup(any());
        assertThat(logCount(payNo)).isEqualTo(3);
    }

    @Test
    void concurrentTopupRefundsRespectLimit() throws Exception {
        String payNo = newPayment("TOPUP", "TP-CONCURRENT", "100.00");
        payService.mockNotify(notifyReq(payNo, "100.00", true));
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch finish = new java.util.concurrent.CountDownLatch(1);
        when(marketingFeignClient.revokeTopup(any())).thenAnswer(call -> {
            entered.countDown();
            finish.await(5, java.util.concurrent.TimeUnit.SECONDS);
            return new MarketingApiDtos.TopupRevokeResp();
        });
        java.util.concurrent.CompletableFuture<PayApiDtos.RefundVO> first =
                java.util.concurrent.CompletableFuture.supplyAsync(() -> payService.refund(refundReq(payNo, "60")));
        try {
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(catchThrowableOfType(() -> payService.refund(refundReq(payNo, "60")), BizException.class))
                    .isNotNull();
        } finally {
            finish.countDown();
            first.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT SUM(amount) FROM pay_refund WHERE status='SUCCESS'", BigDecimal.class))
                .isEqualByComparingTo("60.00");
        verify(marketingFeignClient, times(1)).revokeTopup(any());
    }

    @Test
    void closedOrderIsRefundedExactlyOnce() {
        String payNo = newPayment("ORDER", "O-CLOSED", "28.00");
        TradeApiDtos.PaidResp closed = new TradeApiDtos.PaidResp();
        closed.setStatus("CLOSED");
        closed.setChanged(false);
        when(tradeFeignClient.orderPaid(any(), any())).thenReturn(closed);
        for (int i = 0; i < 2; i++) {
            assertThat(catchThrowableOfType(() -> payService.mockPay(TENANT, payNo, new BigDecimal("28")),
                    BizException.class).getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        }
        assertThat(jdbc.queryForObject("SELECT SUM(amount) FROM pay_refund WHERE status='SUCCESS'", BigDecimal.class))
                .isEqualByComparingTo("28.00");
    }

    @Test
    void timeoutKeepsRefundNumberAndPreventsDoubleCharge() {
        String payNo = newPayment("TOPUP", "TP-REPLAY", "50.00");
        payService.mockNotify(notifyReq(payNo, "50.00", true));
        PayApiDtos.RefundReq req = refundReq(payNo, "20");
        req.setRequestId("request-1");
        when(marketingFeignClient.revokeTopup(any())).thenThrow(new RuntimeException("timeout"))
                .thenReturn(new MarketingApiDtos.TopupRevokeResp());
        assertThat(catchThrowableOfType(() -> payService.refund(req), BizException.class)).isNotNull();
        assertThat(catchThrowableOfType(() -> payService.refund(refundReq(payNo, "40")), BizException.class))
                .isNotNull();
        String no = payService.refund(req).getRefundNo();
        assertThat(payService.refund(req).getRefundNo()).isEqualTo(no);
        ArgumentCaptor<MarketingApiDtos.TopupRevokeReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.TopupRevokeReq.class);
        verify(marketingFeignClient, times(2)).revokeTopup(cap.capture());
        assertThat(cap.getAllValues()).extracting(MarketingApiDtos.TopupRevokeReq::getRefundNo).containsExactly(no, no);
    }

    @Test
    void disabledMockAlsoBlocksCustomerPayment() {
        String no = newPayment("ORDER", "O-TEST", "50.00");
        org.springframework.test.util.ReflectionTestUtils.setField(payService, "mockEnabled", false);
        try {
            assertThat(catchThrowableOfType(() -> payService.mockPay(TENANT, no, new BigDecimal("50")), BizException.class)
                    .getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
            assertThat(payStatus(no)).isEqualTo("INIT");
            verify(tradeFeignClient, never()).orderPaid(any(), any());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(payService, "mockEnabled", true);
        }
    }
}
