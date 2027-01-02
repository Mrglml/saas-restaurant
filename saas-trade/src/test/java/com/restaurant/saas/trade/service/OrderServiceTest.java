package com.restaurant.saas.trade.service;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.mock.http.client.MockClientHttpRequest;
import java.util.concurrent.atomic.AtomicReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 普通订单下单集成测试：CI 临时 MySQL 实例 落库 + 远端 Feign 全部 Mock。
 * 覆盖：成功下单、幂等重放/冲突、锁券后积分失败逆序补偿、库存不足逆序补偿、建支付单失败保留订单可重放恢复。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderServiceTest {

    private static final Long TENANT = 1L;
    private static final Long STORE = 101L;

    @Autowired
    private OrderService orderService;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private ProductFeignClient productFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private PayFeignClient payFeignClient;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM trade_refund_request");
        jdbc.update("DELETE FROM trade_order_promo");
        jdbc.update("DELETE FROM trade_order_item");
        jdbc.update("DELETE FROM trade_order");

        OrgStoreDTO store = new OrgStoreDTO();
        store.setId(STORE);
        store.setTenantId(TENANT);
        store.setBrandId(11L);
        store.setCode("S101");
        store.setName("西湖店");
        when(orgFeignClient.getStore(STORE)).thenReturn(store);

        // 商品生效价：100.00/份，可售
        when(productFeignClient.priceBatch(any())).thenAnswer(inv -> {
            ProductApiDtos.PriceBatchReq preq = inv.getArgument(0);
            List<ProductApiDtos.PriceItem> out = new ArrayList<>();
            for (ProductApiDtos.Item it : preq.getItems()) {
                ProductApiDtos.PriceItem p = new ProductApiDtos.PriceItem();
                p.setProductId(it.getProductId());
                p.setSkuId(it.getSkuId());
                p.setQty(it.getQty());
                p.setSaleable(true);
                p.setEffectivePrice(new BigDecimal("100.00"));
                p.setPriceSource("STORE");
                p.setJoinMemberDiscount(true);
                p.setProductName("招牌牛肉面");
                p.setSpec("大份");
                p.setUnit("份");
                p.setCategoryId(500L);
                out.add(p);
            }
            return out;
        });
        when(productFeignClient.reserve(any())).thenReturn(stockOk());
        when(productFeignClient.release(any())).thenReturn(stockOk());

        when(marketingFeignClient.calculate(any())).thenReturn(calcResp("200.00", "20.00", "0.00", "0.00",
                "180.00", 0, "hash-ok"));
        when(marketingFeignClient.lockCoupon(any())).thenReturn(new MarketingApiDtos.CouponOpResp());
        when(marketingFeignClient.releaseCoupon(any())).thenReturn(new MarketingApiDtos.CouponOpResp());

        MemberApiDtos.PointsResult pr = new MemberApiDtos.PointsResult();
        pr.setMemberId(7L);
        when(memberFeignClient.pointsDeduct(any())).thenReturn(pr);
        when(memberFeignClient.pointsRelease(any())).thenReturn(pr);

        when(payFeignClient.createPayment(any())).thenReturn(new PayApiDtos.PaymentVO());
    }

    private static ProductApiDtos.StockOpResult stockOk() {
        ProductApiDtos.StockOpResult r = new ProductApiDtos.StockOpResult();
        r.setSuccess(true);
        return r;
    }

    private static ProductApiDtos.StockOpResult stockFail(Long productId, String reason) {
        ProductApiDtos.StockOpResult r = new ProductApiDtos.StockOpResult();
        r.setSuccess(false);
        ProductApiDtos.Failed f = new ProductApiDtos.Failed();
        f.setId(productId);
        f.setReason(reason);
        r.setFailed(Collections.singletonList(f));
        return r;
    }

    private static MarketingApiDtos.CalculateResp calcResp(String total, String promo, String coupon, String points,
                                                           String payable, int usedPoints, String hash) {
        MarketingApiDtos.CalculateResp resp = new MarketingApiDtos.CalculateResp();
        resp.setTotalAmount(new BigDecimal(total));
        resp.setPromoAmount(new BigDecimal(promo));
        resp.setCouponAmount(new BigDecimal(coupon));
        resp.setPointsAmount(new BigDecimal(points));
        resp.setPayableAmount(new BigDecimal(payable));
        resp.setUsedPoints(usedPoints);
        resp.setPointsAvailable(1000);
        resp.setCalcHash(hash);
        resp.setGiftItems(new ArrayList<>());
        resp.setAvailableCoupons(new ArrayList<>());
        resp.setInvolvedActivityIds(new ArrayList<>());
        resp.setSteps(new ArrayList<>());
        return resp;
    }

    private static TradeDtos.OrderCreateReq req(Long memberId, Long couponId, Integer usePoints, TradeDtos.OrderItemReq... items) {
        TradeDtos.OrderCreateReq r = new TradeDtos.OrderCreateReq();
        r.setStoreId(STORE);
        r.setMemberId(memberId);
        r.setCouponInstanceId(couponId);
        r.setUsePoints(usePoints);
        r.setItems(new ArrayList<>(Arrays.asList(items)));
        return r;
    }

    private static TradeDtos.OrderItemReq item(long productId, int qty) {
        TradeDtos.OrderItemReq it = new TradeDtos.OrderItemReq();
        it.setProductId(productId);
        it.setQty(qty);
        return it;
    }

    private static UserContext ctx() {
        UserContext c = new UserContext();
        c.setTenantId(TENANT);
        c.setUserId(1L);
        c.setDataScope("ALL");
        return c;
    }

    private int orderCount(String orderNo) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE order_no = ?", Integer.class, orderNo);
        return n == null ? 0 : n;
    }

    @Test
    @DisplayName("成功下单：占位 → 试算 → 预扣库存 → 落单+明细 → 建支付单")
    void createSuccessPersistsOrderAndItems() {
        TradeDtos.OrderCreateVO vo = orderService.create(ctx(), "idem-ok-1", req(null, null, null, item(1001L, 2)));

        assertThat(vo.getOrderNo()).startsWith("O").hasSize(19);
        assertThat(vo.getStatus()).isEqualTo("CREATED");
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("200.00");
        assertThat(vo.getPromoAmount()).isEqualByComparingTo("20.00");
        assertThat(vo.getPayableAmount()).isEqualByComparingTo("180.00");
        assertThat(vo.getUsedPoints()).isEqualTo(0);
        assertThat(vo.getCalcHash()).isEqualTo("hash-ok");
        assertThat(vo.getPayNo()).isEqualTo("P" + vo.getOrderNo().substring(1));
        assertThat(vo.getPayStatus()).isEqualTo("INIT");

        // 订单落库
        assertThat(orderCount(vo.getOrderNo())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM trade_order WHERE order_no = ?", String.class, vo.getOrderNo()))
                .isEqualTo("CREATED");
        assertThat(jdbc.queryForObject("SELECT payable_amount FROM trade_order WHERE order_no = ?", BigDecimal.class, vo.getOrderNo()))
                .isEqualByComparingTo("180.00");
        // 明细落库：原价 100 × 2 = 200
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                Integer.class, vo.getOrderNo())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT amount FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                BigDecimal.class, vo.getOrderNo())).isEqualByComparingTo("200.00");

        // 远端调用：试算 → 预扣库存 → 建支付单，支付单金额=应付金额
        verify(marketingFeignClient, times(1)).calculate(any());
        verify(productFeignClient, times(1)).reserve(any());
        verify(marketingFeignClient, never()).lockCoupon(any());
        verify(memberFeignClient, never()).pointsDeduct(any());
        ArgumentCaptor<PayApiDtos.PaymentCreateReq> payCap = ArgumentCaptor.forClass(PayApiDtos.PaymentCreateReq.class);
        verify(payFeignClient, times(1)).createPayment(payCap.capture());
        assertThat(payCap.getValue().getPayNo()).isEqualTo(vo.getPayNo());
        assertThat(payCap.getValue().getBizNo()).isEqualTo(vo.getOrderNo());
        assertThat(payCap.getValue().getAmount()).isEqualByComparingTo("180.00");
        assertThat(payCap.getValue().getBizType()).isEqualTo("ORDER");
    }

    @Test
    @DisplayName("幂等重放：相同 Idempotency-Key + 相同请求体返回同一订单，不重复试算/扣库存")
    void idempotentReplayReturnsSameOrder() {
        TradeDtos.OrderCreateReq req = req(null, null, null, item(1001L, 2));
        TradeDtos.OrderCreateVO first = orderService.create(ctx(), "idem-replay-1", req);
        TradeDtos.OrderCreateVO second = orderService.create(ctx(), "idem-replay-1", req);

        assertThat(second.getOrderNo()).isEqualTo(first.getOrderNo());
        assertThat(second.getPayableAmount()).isEqualByComparingTo("180.00");
        verify(marketingFeignClient, times(1)).calculate(any());
        verify(productFeignClient, times(1)).reserve(any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE idempotent_token = 'idem-replay-1'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("幂等冲突：相同 Idempotency-Key 但请求体不同 → 40902")
    void idempotentConflictWhenBodyChanged() {
        orderService.create(ctx(), "idem-conflict-1", req(null, null, null, item(1001L, 2)));
        BizException ex = catchThrowableOfType(
                () -> orderService.create(ctx(), "idem-conflict-1", req(null, null, null, item(1001L, 3))),
                BizException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.IDEMPOTENT_CONFLICT.getCode());
        verify(marketingFeignClient, times(1)).calculate(any());
    }

    @Test
    @DisplayName("逆序补偿：已锁券并扣积分后库存不足 → 返还积分 + 释放券，占位单删除")
    void compensateWhenStockInsufficient() {
        when(marketingFeignClient.calculate(any())).thenReturn(calcResp("200.00", "0.00", "10.00", "30.00",
                "160.00", 30, "hash-stock"));
        when(productFeignClient.reserve(any())).thenReturn(stockFail(1001L, "库存不足"));

        TradeDtos.OrderCreateReq req = req(7L, 9001L, 30, item(1001L, 2));
        BizException ex = catchThrowableOfType(() -> orderService.create(ctx(), "idem-stock-fail", req), BizException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH.getCode());
        assertThat(ex.getMessage()).contains("库存不足");

        ArgumentCaptor<MarketingApiDtos.CouponOpReq> lockCap = ArgumentCaptor.forClass(MarketingApiDtos.CouponOpReq.class);
        ArgumentCaptor<MarketingApiDtos.CouponOpReq> unlockCap = ArgumentCaptor.forClass(MarketingApiDtos.CouponOpReq.class);
        verify(marketingFeignClient, times(1)).lockCoupon(lockCap.capture());
        verify(marketingFeignClient, times(1)).releaseCoupon(unlockCap.capture());
        assertThat(unlockCap.getValue().getOrderNo()).isEqualTo(lockCap.getValue().getOrderNo());
        assertThat(unlockCap.getValue().getInstanceId()).isEqualTo(9001L);

        ArgumentCaptor<MemberApiDtos.PointsReq> deductCap = ArgumentCaptor.forClass(MemberApiDtos.PointsReq.class);
        ArgumentCaptor<MemberApiDtos.PointsReq> releaseCap = ArgumentCaptor.forClass(MemberApiDtos.PointsReq.class);
        verify(memberFeignClient, times(1)).pointsDeduct(deductCap.capture());
        verify(memberFeignClient, times(1)).pointsRelease(releaseCap.capture());
        assertThat(releaseCap.getValue().getPoints()).isEqualTo(30);
        assertThat(releaseCap.getValue().getMemberId()).isEqualTo(7L);
        assertThat(releaseCap.getValue().getBizNo()).isEqualTo(deductCap.getValue().getBizNo());

        // 未预扣成功，无需释放库存；也未建支付单
        verify(productFeignClient, never()).release(any());
        verify(payFeignClient, never()).createPayment(any());
        // 占位订单被清理
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE idempotent_token = 'idem-stock-fail'", Integer.class))
                .isEqualTo(0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order_item", Integer.class)).isEqualTo(0);
    }

    @Test
    @DisplayName("逆序补偿：锁券成功但扣积分失败 → 仅释放券，不触碰库存，占位单删除")
    void compensateWhenPointsDeductFails() {
        when(marketingFeignClient.calculate(any())).thenReturn(calcResp("200.00", "0.00", "10.00", "30.00",
                "160.00", 30, "hash-points-fail"));
        when(memberFeignClient.pointsDeduct(any())).thenThrow(new BizException(ErrorCode.POINTS_NOT_ENOUGH, "积分不足，当前可用 0"));

        TradeDtos.OrderCreateReq req = req(7L, 9001L, 30, item(1001L, 2));
        BizException ex = catchThrowableOfType(() -> orderService.create(ctx(), "idem-points-fail", req), BizException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.POINTS_NOT_ENOUGH.getCode());

        verify(marketingFeignClient, times(1)).lockCoupon(any());
        verify(marketingFeignClient, times(1)).releaseCoupon(any());
        verify(productFeignClient, never()).reserve(any());
        verify(productFeignClient, never()).release(any());
        verify(memberFeignClient, never()).pointsRelease(any());
        verify(payFeignClient, never()).createPayment(any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE idempotent_token = 'idem-points-fail'", Integer.class))
                .isEqualTo(0);
    }

    @Test
    @DisplayName("建支付单失败：订单已成立不回滚，保留订单可凭同一幂等键重放补建支付单")
    void payFailureKeepsOrderAndReplayRecovers() {
        when(payFeignClient.createPayment(any())).thenThrow(new RuntimeException("pay service down")).thenReturn(new PayApiDtos.PaymentVO());

        TradeDtos.OrderCreateReq req = req(null, null, null, item(1001L, 2));
        BizException ex = catchThrowableOfType(() -> orderService.create(ctx(), "idem-pay-fail", req), BizException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());

        // 订单与明细已落库（不回滚，不补偿）
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE idempotent_token = 'idem-pay-fail'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order_item", Integer.class)).isEqualTo(1);
        verify(productFeignClient, never()).release(any());
        String orderNo = jdbc.queryForObject("SELECT order_no FROM trade_order WHERE idempotent_token = 'idem-pay-fail'", String.class);

        // 相同幂等键重放：不重复试算/扣库存，补建支付单并返回同一订单
        TradeDtos.OrderCreateVO replay = orderService.create(ctx(), "idem-pay-fail", req);
        assertThat(replay.getOrderNo()).isEqualTo(orderNo);
        assertThat(replay.getPayNo()).isEqualTo("P" + orderNo.substring(1));
        verify(marketingFeignClient, times(1)).calculate(any());
        verify(productFeignClient, times(1)).reserve(any());
        verify(payFeignClient, times(2)).createPayment(any());
    }

    @Test
    @DisplayName("参数校验：缺少 Idempotency-Key / 空 items / storeId 缺失 → 40001")
    void createValidation() {
        BizException noKey = catchThrowableOfType(
                () -> orderService.create(ctx(), " ", req(null, null, null, item(1001L, 1))), BizException.class);
        assertThat(noKey.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        BizException noItems = catchThrowableOfType(
                () -> orderService.create(ctx(), "idem-val-1", req(null, null, null)), BizException.class);
        assertThat(noItems.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        TradeDtos.OrderCreateReq noStore = req(null, null, null, item(1001L, 1));
        noStore.setStoreId(null);
        BizException ex = catchThrowableOfType(() -> orderService.create(ctx(), "idem-val-2", noStore), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        verify(marketingFeignClient, never()).calculate(any());
    }

    @Test
    @DisplayName("内部只读订单摘要：按租户+订单号返回状态/金额/商品明细；缺参数 40001、不存在 40401")
    void internalOrderBrief() {
        TradeDtos.OrderCreateVO created = orderService.create(ctx(), "idem-internal-brief", req(null, null, null, item(1001L, 2)));
        TradeApiDtos.OrderBrief brief = orderService.internalBrief(TENANT, created.getOrderNo());
        assertThat(brief.getOrderNo()).isEqualTo(created.getOrderNo());
        assertThat(brief.getOrderType()).isEqualTo("NORMAL");
        assertThat(brief.getStatus()).isEqualTo("CREATED");
        assertThat(brief.getStoreId()).isEqualTo(STORE);
        assertThat(brief.getTotalAmount()).isEqualByComparingTo("200.00");
        assertThat(brief.getPromoAmount()).isEqualByComparingTo("20.00");
        assertThat(brief.getPayableAmount()).isEqualByComparingTo("180.00");
        assertThat(brief.getItems()).hasSize(1);
        assertThat(brief.getItems().get(0).getProductName()).isEqualTo("招牌牛肉面");
        assertThat(brief.getItems().get(0).getQty()).isEqualTo(2);
        assertThat(brief.getItems().get(0).getAmount()).isEqualByComparingTo("200.00");

        BizException e1 = catchThrowableOfType(() -> orderService.internalBrief(null, created.getOrderNo()), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException e2 = catchThrowableOfType(() -> orderService.internalBrief(TENANT, " "), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException e3 = catchThrowableOfType(() -> orderService.internalBrief(TENANT, "O000000000000000000"), BizException.class);
        assertThat(e3.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e3.getMessage()).contains("订单不存在");
        // 其他租户查不到（租户隔离）
        BizException e4 = catchThrowableOfType(() -> orderService.internalBrief(2L, created.getOrderNo()), BizException.class);
        assertThat(e4.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ===================== 退款（部分退款 / 多次退款 / 奖励追回 / 异常回滚） =====================

    private static PayApiDtos.RefundVO refundOk(String refundNo, String amount) {
        PayApiDtos.RefundVO rv = new PayApiDtos.RefundVO();
        rv.setRefundNo(refundNo);
        rv.setStatus("SUCCESS");
        rv.setAmount(new BigDecimal(amount));
        return rv;
    }

    private static TradeDtos.RefundReq refundReq(String amount, String reason) {
        TradeDtos.RefundReq r = new TradeDtos.RefundReq();
        r.setAmount(amount == null ? null : new BigDecimal(amount));
        r.setReason(reason);
        return r;
    }

    private String createPaidOrder(String idemKey, long memberId) {
        when(productFeignClient.settle(any())).thenReturn(stockOk());
        when(marketingFeignClient.dispatchRewards(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        TradeDtos.OrderCreateVO created = orderService.create(ctx(), idemKey, req(memberId, null, null, item(1001L, 2)));
        TradeApiDtos.PaidReq paid = new TradeApiDtos.PaidReq();
        paid.setTenantId(TENANT);
        paid.setPayNo(created.getPayNo());
        paid.setAmount(created.getPayableAmount());
        TradeApiDtos.PaidResp pr = orderService.orderPaid(created.getOrderNo(), paid);
        assertThat(pr.getStatus()).isEqualTo("PAID");
        return created.getOrderNo();
    }

    @Test
    @DisplayName("部分退款 + 再次退剩余：第一次保持 PAID 累计已退 50/剩余 130，第二次退完置 REFUNDED 并释放库存；两次都调用奖励追回")
    void partialAndFullRefundFlow() {
        String orderNo = createPaidOrder("idem-refund-1", 1001L);
        when(payFeignClient.refund(any()))
                .thenReturn(refundOk("RF-1", "50.00"))
                .thenReturn(refundOk("RF-2", "130.00"));

        TradeDtos.RefundResultVO first = orderService.refund(ctx(), orderNo, refundReq("50.00", "少送一份"));
        assertThat(first.getOrderStatus()).isEqualTo("PAID");
        assertThat(first.getRefundStatus()).isEqualTo("SUCCESS");
        assertThat(first.getAmount()).isEqualByComparingTo("50.00");
        assertThat(first.getRefundedAmount()).isEqualByComparingTo("50.00");
        assertThat(first.getRemainingRefundable()).isEqualByComparingTo("130.00");
        assertThat(first.getFullRefund()).isFalse();
        TradeDtos.OrderVO afterFirst = orderService.get(ctx(), orderNo);
        assertThat(afterFirst.getStatus()).isEqualTo("PAID");
        assertThat(afterFirst.getRefundedAmount()).isEqualByComparingTo("50.00");
        verify(productFeignClient, never()).release(any());
        ArgumentCaptor<MarketingApiDtos.RevokeReq> rev1 = ArgumentCaptor.forClass(MarketingApiDtos.RevokeReq.class);
        verify(marketingFeignClient, times(1)).revokeRewards(rev1.capture());
        assertThat(rev1.getValue().getOrderNo()).isEqualTo(orderNo);
        assertThat(rev1.getValue().getMemberId()).isEqualTo(1001L);
        assertThat(rev1.getValue().getRefundAmount()).isEqualByComparingTo("50.00");
        assertThat(rev1.getValue().getRefundedTotal()).isEqualByComparingTo("50.00");
        assertThat(rev1.getValue().getPaidAmount()).isEqualByComparingTo("180.00");
        assertThat(rev1.getValue().getFullRefund()).isFalse();

        // 第二次不传金额 → 默认退剩余可退 130.00，退完置 REFUNDED + 释放库存 + 追回 fullRefund=true
        TradeDtos.RefundResultVO second = orderService.refund(ctx(), orderNo, refundReq(null, "全部不要了"));
        assertThat(second.getOrderStatus()).isEqualTo("REFUNDED");
        assertThat(second.getRefundedAmount()).isEqualByComparingTo("180.00");
        assertThat(second.getRemainingRefundable()).isEqualByComparingTo("0.00");
        assertThat(second.getFullRefund()).isTrue();
        TradeDtos.OrderVO afterSecond = orderService.get(ctx(), orderNo);
        assertThat(afterSecond.getStatus()).isEqualTo("REFUNDED");
        assertThat(afterSecond.getRefundedAmount()).isEqualByComparingTo("180.00");
        verify(productFeignClient, times(1)).release(any());
        ArgumentCaptor<MarketingApiDtos.RevokeReq> rev2 = ArgumentCaptor.forClass(MarketingApiDtos.RevokeReq.class);
        verify(marketingFeignClient, times(2)).revokeRewards(rev2.capture());
        assertThat(rev2.getValue().getFullRefund()).isTrue();
        assertThat(rev2.getValue().getRefundedTotal()).isEqualByComparingTo("180.00");
        assertThat(rev2.getValue().getRefundAmount()).isEqualByComparingTo("130.00");
        // 已全额退款（REFUNDED）后再次申请退款：状态已变化 40904
        BizException again = catchThrowableOfType(() -> orderService.refund(ctx(), orderNo, refundReq("1.00", "x")), BizException.class);
        assertThat(again.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
    }

    @Test
    @DisplayName("退款校验：未支付订单不可退（STATE_CHANGED）；金额<=0 或超过可退金额 40001；支付退款失败回滚状态")
    void refundValidationAndPayFailureRevert() {
        TradeDtos.OrderCreateVO unpaid = orderService.create(ctx(), "idem-refund-unpaid", req(1001L, null, null, item(1001L, 1)));
        BizException notPaid = catchThrowableOfType(
                () -> orderService.refund(ctx(), unpaid.getOrderNo(), refundReq("10.00", "x")), BizException.class);
        assertThat(notPaid.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        verify(payFeignClient, never()).refund(any());

        String orderNo = createPaidOrder("idem-refund-2", 1001L);
        BizException zero = catchThrowableOfType(
                () -> orderService.refund(ctx(), orderNo, refundReq("0", "x")), BizException.class);
        assertThat(zero.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException negative = catchThrowableOfType(
                () -> orderService.refund(ctx(), orderNo, refundReq("-5", "x")), BizException.class);
        assertThat(negative.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException over = catchThrowableOfType(
                () -> orderService.refund(ctx(), orderNo, refundReq("200.00", "x")), BizException.class);
        assertThat(over.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(over.getMessage()).contains("可退 180.00");

        // 网络中断时不能推断渠道失败，保留原请求等待重放
        TradeDtos.RefundReq retry = refundReq("50.00", "补偿");
        retry.setRequestId("request-retry");
        doThrow(new RuntimeException("pay down")).when(payFeignClient).refund(any());
        BizException payFail = catchThrowableOfType(
                () -> orderService.refund(ctx(), orderNo, retry), BizException.class);
        assertThat(payFail).isNotNull();
        TradeDtos.OrderVO afterFail = orderService.get(ctx(), orderNo);
        assertThat(afterFail.getStatus()).isEqualTo("REFUNDING");
        assertThat(afterFail.getRefundedAmount()).isEqualByComparingTo("0");

        // 奖励追回失败不影响退款成功
        doReturn(refundOk("RF-3", "50.00")).when(payFeignClient).refund(any());
        doThrow(new RuntimeException("marketing down")).when(marketingFeignClient).revokeRewards(any());
        TradeDtos.RefundResultVO ok = orderService.refund(ctx(), orderNo, retry);
        assertThat(orderService.refund(ctx(), orderNo, retry).getRefundNo()).isEqualTo("RF-3");
        verify(payFeignClient, times(2)).refund(any());
        assertThat(ok.getOrderStatus()).isEqualTo("PAID");
        assertThat(ok.getRefundedAmount()).isEqualByComparingTo("50.00");
    }

    @Test
    @DisplayName("无会员订单退款不调用奖励追回接口")
    void refundWithoutMemberSkipsRewardRevoke() {
        when(productFeignClient.settle(any())).thenReturn(stockOk());
        TradeDtos.OrderCreateVO created = orderService.create(ctx(), "idem-refund-nomember", req(null, null, null, item(1001L, 1)));
        TradeApiDtos.PaidReq paid = new TradeApiDtos.PaidReq();
        paid.setTenantId(TENANT);
        paid.setPayNo(created.getPayNo());
        paid.setAmount(created.getPayableAmount());
        orderService.orderPaid(created.getOrderNo(), paid);
        when(payFeignClient.refund(any())).thenReturn(refundOk("RF-4", created.getPayableAmount().toPlainString()));

        TradeDtos.RefundResultVO vo = orderService.refund(ctx(), created.getOrderNo(), refundReq(null, "退"));
        assertThat(vo.getOrderStatus()).isEqualTo("REFUNDED");
        verify(marketingFeignClient, never()).revokeRewards(any());
    }

    @Test
    void retryOnlyUnfinishedReleaseSteps() {
        TradeDtos.OrderCreateVO order = orderService.create(ctx(), "retry-release", req(0L, null, null, item(1001L, 2)));
        PayApiDtos.PaymentVO closed = new PayApiDtos.PaymentVO();
        closed.setStatus("CLOSED");
        when(payFeignClient.closePayment(any(), any())).thenReturn(closed);
        when(productFeignClient.release(any())).thenThrow(new RuntimeException("timeout"))
                .thenReturn(stockFail(1001L, "missing"), stockOk());
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThat(orderService.cancel(ctx(), order.getOrderNo(), "cancel").getReleaseDone())
                    .isEqualTo(attempt == 2 ? 1 : 0);
        }
        verify(payFeignClient, times(1)).closePayment(any(), any());
        verify(productFeignClient, times(3)).release(any());
    }

    @Test
    void callbackChecksPaymentAndTenantEvenForDuplicateOrderNumbers() {
        TradeDtos.OrderCreateVO order = orderService.create(ctx(), "tenant-callback", req(0L, null, null, item(1001L, 2)));
        jdbc.update("INSERT INTO trade_order (tenant_id,order_no,idempotent_token,store_id,total_amount,payable_amount,expire_time) "
                + "SELECT 2,order_no,idempotent_token,store_id,total_amount,payable_amount,expire_time FROM trade_order WHERE tenant_id=1");
        TradeApiDtos.PaidReq callback = new TradeApiDtos.PaidReq();
        callback.setTenantId(TENANT);
        callback.setAmount(order.getPayableAmount());
        callback.setPayNo("incorrect");
        assertThat(catchThrowableOfType(() -> orderService.orderPaid(order.getOrderNo(), callback), BizException.class))
                .isNotNull();
        callback.setPayNo(order.getPayNo());
        assertThat(orderService.orderPaid(order.getOrderNo(), callback).getChanged()).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM trade_order WHERE tenant_id=1", String.class)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT status FROM trade_order WHERE tenant_id=2", String.class)).isEqualTo("CREATED");
    }

    @Test
    void mismatchedRefundAmountRemainsPendingForReconciliation() {
        String no = createPaidOrder("mismatch", 1001L);
        when(payFeignClient.refund(any())).thenReturn(refundOk("rf", "90"));
        assertThat(catchThrowableOfType(() -> orderService.refund(ctx(), no, refundReq(null, "退")), BizException.class))
                .isNotNull();
        assertThat(orderService.get(ctx(), no).getStatus()).isEqualTo("REFUNDING");
        jdbc.update("UPDATE trade_refund_request SET updated_at=NOW()-INTERVAL 5 MINUTE");
        when(payFeignClient.refund(any())).thenReturn(refundOk("rf", "180"));
        orderService.retryRefunds();
        assertThat(orderService.get(ctx(), no).getStatus()).isEqualTo("REFUNDED");
    }

    @Test
    void loginCodesRequireConfiguredSenderAndAreSessionBoundAndSingleUse() {
        CustomerSession guest = new CustomerSession();
        guest.setTenantId(TENANT);
        guest.setGid("guest-1");
        String phone = "13800000000";
        CustomerLoginCodes disabled = new CustomerLoginCodes(jdbc, new RestTemplateBuilder(), false, "123456", "", "", "");
        assertThat(catchThrowableOfType(() -> disabled.verify(guest, phone, "123456"), BizException.class)
                .getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        AtomicReference<MockRestServiceServer> server = new AtomicReference<>();
        RestTemplateBuilder builder = new RestTemplateBuilder().additionalCustomizers(
                http -> server.set(MockRestServiceServer.bindTo(http).build()));
        CustomerLoginCodes codes = new CustomerLoginCodes(jdbc, builder, false, "123456",
                "https://sms.invalid/send", "test", "0123456789abcdef0123456789abcdef");
        AtomicReference<String> sent = new AtomicReference<>();
        server.get().expect(org.springframework.test.web.client.ExpectedCount.times(2),
                org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("https://sms.invalid/send"))
                .andRespond(request -> {
                    sent.set(new ObjectMapper().readTree(((MockClientHttpRequest) request).getBodyAsBytes())
                            .get("code").asText());
                    return new org.springframework.mock.http.client.MockClientHttpResponse(new byte[0],
                            org.springframework.http.HttpStatus.NO_CONTENT);
                });
        codes.send(guest, phone);
        assertThat(sent.get()).hasSize(6);
        assertThat(catchThrowableOfType(() -> codes.send(guest, phone), BizException.class)
                .getCode()).isEqualTo(ErrorCode.RATE_LIMITED.getCode());
        guest.setGid("guest-2");
        assertThat(catchThrowableOfType(() -> codes.verify(guest, phone, sent.get()), BizException.class)).isNotNull();
        guest.setGid("guest-1");
        codes.verify(guest, phone, sent.get());
        assertThat(catchThrowableOfType(() -> codes.verify(guest, phone, sent.get()), BizException.class)).isNotNull();
        jdbc.update("UPDATE trade_login_code SET issued_at=NOW()-INTERVAL 10 MINUTE");
        codes.send(guest, phone);
        jdbc.update("UPDATE trade_login_code SET issued_at=NOW()-INTERVAL 10 MINUTE");
        assertThat(catchThrowableOfType(() -> codes.verify(guest, phone, sent.get()), BizException.class)).isNotNull();
        server.get().verify();
    }

    @Test
    void closedStoreRejectsNewOrders() {
        orgFeignClient.getStore(STORE).setBusinessStatus(0);
        BizException failure = catchThrowableOfType(() -> orderService.create(ctx(),"closed-store",
                req(null,null,null,item(1001L,1))),BizException.class);
        assertThat(failure).hasMessageContaining("打烊");
    }

    @Autowired private OrderRecovery recovery;

    @Test
    void lostStockResponseAndFailedReleaseRecoverOnlyOutstandingSteps() {
        when(marketingFeignClient.calculate(any())).thenReturn(calcResp("200.00","0.00","10.00","30.00","160.00",30,"hash-r"));
        when(productFeignClient.reserve(any())).thenThrow(new RuntimeException("lost response"));
        when(productFeignClient.release(any())).thenThrow(new RuntimeException("offline")).thenReturn(stockOk());
        TradeDtos.OrderCreateReq request=req(7L,9001L,30,item(1001L,2));
        assertThat(catchThrowableOfType(()->orderService.create(ctx(),"recover-order",request),BizException.class)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT recovery_steps FROM trade_order WHERE idempotent_token='recover-order'",Integer.class)).isEqualTo(1);
        jdbc.update("UPDATE trade_order SET recovery_at=NOW() WHERE idempotent_token='recover-order'");
        recovery.sweep();
        recovery.sweep();
        verify(memberFeignClient,times(1)).pointsRelease(any());
        verify(marketingFeignClient,times(1)).releaseCoupon(any());
        verify(productFeignClient,times(2)).release(org.mockito.ArgumentMatchers.argThat(r->r.isBookingOnly()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE idempotent_token='recover-order'",Integer.class)).isZero();
    }

    @Test
    void paidActionsRetryWithoutDoubleRewards() {
        when(marketingFeignClient.calculate(any())).thenReturn(calcResp("200.00","0.00","10.00","0.00","190.00",0,"hash-paid"));
        MarketingApiDtos.CouponOpResp used=new MarketingApiDtos.CouponOpResp();
        used.setStatus("USED");
        when(marketingFeignClient.useCoupon(any())).thenThrow(new RuntimeException("offline")).thenReturn(used);
        when(productFeignClient.settle(any())).thenReturn(stockOk());
        MarketingApiDtos.DispatchResp reward=new MarketingApiDtos.DispatchResp();
        reward.setOrderRewardApplied(true);
        when(marketingFeignClient.dispatchRewards(any())).thenThrow(new RuntimeException("lost")).thenReturn(reward);
        TradeDtos.OrderCreateVO created=orderService.create(ctx(),"paid-retry",req(7L,9001L,0,item(1001L,2)));
        TradeApiDtos.PaidReq paid=new TradeApiDtos.PaidReq();
        paid.setTenantId(TENANT);
        paid.setPayNo(created.getPayNo());
        paid.setAmount(created.getPayableAmount());
        orderService.orderPaid(created.getOrderNo(),paid);
        assertThat(jdbc.queryForObject("SELECT recovery_steps FROM trade_order WHERE idempotent_token='paid-retry'",Integer.class)).isEqualTo(12);
        jdbc.update("UPDATE trade_order SET recovery_at=NOW() WHERE idempotent_token='paid-retry'");
        recovery.sweep();
        recovery.sweep();
        verify(productFeignClient,times(1)).settle(any());
        verify(marketingFeignClient,times(2)).useCoupon(any());
        verify(marketingFeignClient,times(2)).dispatchRewards(any());
        verify(memberFeignClient,never()).pointsAdd(any());
        assertThat(jdbc.queryForObject("SELECT recovery_steps FROM trade_order WHERE idempotent_token='paid-retry'",Integer.class)).isZero();
    }
}
