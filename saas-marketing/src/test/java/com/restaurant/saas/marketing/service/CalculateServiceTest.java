package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

/**
 * 8 步试算引擎黄金用例（docs/05 §4）：
 * ITEM_PRICE → QTY → COMBO → MEMBER → FULL → COUPON → POINTS → (支付后发奖)。
 * 纯单元测试：mock 活动查询/会员远程/券服务，仅券的 deductOf 走真实实现。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CalculateServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Long TENANT = 1L;
    private static final Long STORE = 100L;
    private static final Long BRAND = 10L;

    @Mock
    private ActivityService activityService;
    @Mock
    private MemberFeignClient memberFeignClient;
    @Mock
    private OrgLookupService orgLookup;

    private CouponService couponService;
    private CalculateService calculateService;

    @BeforeEach
    void setUp() throws Exception {
        couponService = Mockito.spy(new CouponService(null, null, null, null, null, null, null));
        calculateService = new CalculateService(activityService, couponService, memberFeignClient, orgLookup);
        when(activityService.parse(anyString())).thenAnswer(inv -> {
            String s = inv.getArgument(0);
            return s == null || s.trim().isEmpty() ? MAPPER.createObjectNode() : MAPPER.readTree(s);
        });
        doReturn(Collections.emptyList()).when(couponService).memberUnusedCoupons(anyLong(), anyLong(), any());
    }

    // ===================== ①~⑤ 定价链路 =====================

    @Test
    @DisplayName("完整 7 步链路：商品特价 → 满量减 → 满减，金额与步骤正确")
    void eightStepsGoldenFlow() {
        MktActivity special = act(1L, "ITEM_SPECIAL_PRICE", "{}");
        MktActivity qtyReduce = act(2L, "QTY_REDUCE", "{\"qty\":2,\"reduceAmount\":5}");
        MktActivity fullReduce = act(3L, "ORDER_FULL_REDUCE", "{\"thresholdAmount\":40,\"reduceAmount\":8}");
        List<MktActivityItem> specialItems = Collections.singletonList(
                item(1L, "PRODUCT", 1001L, "18.00", null));
        List<MktActivityItem> qtyItems = Collections.singletonList(
                item(2L, "PRODUCT", 1001L, null, null));
        stubActivities(Arrays.asList(special, qtyReduce, fullReduce),
                itemsMap(1L, specialItems, 2L, qtyItems, 3L, Collections.emptyList()));

        MarketingApiDtos.CalculateReq req = req(item(1001L, 3, "20.00"));
        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req);

        // 60.00 → 特价 18×3=54.00（减 6.00）→ 满 2 件减 5.00 = 49.00 → 满 40 减 8.00 = 41.00
        assertThat(resp.getTotalAmount()).isEqualByComparingTo("60.00");
        assertThat(resp.getPromoAmount()).isEqualByComparingTo("19.00");
        assertThat(resp.getCouponAmount()).isEqualByComparingTo("0.00");
        assertThat(resp.getPointsAmount()).isEqualByComparingTo("0.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("41.00");
        assertThat(resp.getDegraded()).isFalse();

        List<String> stages = new ArrayList<>();
        for (MarketingApiDtos.Step s : resp.getSteps()) stages.add(s.getStage());
        assertThat(stages).containsExactly("ITEM_PRICE", "QTY", "COMBO", "MEMBER", "FULL", "COUPON", "POINTS");
        assertThat(stepOf(resp, "ITEM_PRICE").getDiscount()).isEqualByComparingTo("6.00");
        assertThat(stepOf(resp, "ITEM_PRICE").getAfter()).isEqualByComparingTo("54.00");
        assertThat(stepOf(resp, "QTY").getDiscount()).isEqualByComparingTo("5.00");
        assertThat(stepOf(resp, "QTY").getAfter()).isEqualByComparingTo("49.00");
        assertThat(stepOf(resp, "MEMBER").getDiscount()).isEqualByComparingTo("0.00");
        assertThat(stepOf(resp, "FULL").getDiscount()).isEqualByComparingTo("8.00");
        assertThat(stepOf(resp, "FULL").getAfter()).isEqualByComparingTo("41.00");
        assertThat(stepOf(resp, "COUPON").getAfter()).isEqualByComparingTo("41.00");
        assertThat(stepOf(resp, "POINTS").getAfter()).isEqualByComparingTo("41.00");

        assertThat(resp.getInvolvedActivityIds()).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(resp.getCalcHash()).hasSize(64);
    }

    @Test
    @DisplayName("商品价：特价与折扣取最低，折扣更低时覆盖特价")
    void itemPricePicksLowest() {
        MktActivity special = act(1L, "ITEM_SPECIAL_PRICE", "{}");
        MktActivity discount80 = act(2L, "ITEM_DISCOUNT", "{\"discountRate\":0.8}");
        stubActivities(Arrays.asList(special, discount80),
                itemsMap(1L, Collections.singletonList(item(1L, "PRODUCT", 1001L, "16.00", null)),
                        2L, Collections.singletonList(item(2L, "PRODUCT", 1001L, null, null))));
        // 特价 16 与 8 折 16 打平 → 促销价优先
        MarketingApiDtos.CalculateResp tie = calculateService.calculate(req(item(1001L, 1, "20.00")));
        assertThat(tie.getPayableAmount()).isEqualByComparingTo("16.00");
        assertThat(stepOf(tie, "ITEM_PRICE").getHits().get(0).getType()).isEqualTo("ITEM_SPECIAL_PRICE");

        // 再来一个 7 折（14.00）→ 取最低
        MktActivity discount70 = act(3L, "ITEM_DISCOUNT", "{\"discountRate\":0.7}");
        stubActivities(Arrays.asList(special, discount80, discount70),
                itemsMap(1L, Collections.singletonList(item(1L, "PRODUCT", 1001L, "16.00", null)),
                        2L, Collections.singletonList(item(2L, "PRODUCT", 1001L, null, null)),
                        3L, Collections.singletonList(item(3L, "PRODUCT", 1001L, null, null))));
        MarketingApiDtos.CalculateResp lowest = calculateService.calculate(req(item(1001L, 1, "20.00")));
        assertThat(lowest.getPayableAmount()).isEqualByComparingTo("14.00");
        assertThat(stepOf(lowest, "ITEM_PRICE").getDiscount()).isEqualByComparingTo("6.00");
        MarketingApiDtos.StepHit hit = stepOf(lowest, "ITEM_PRICE").getHits().get(0);
        assertThat(hit.getActivityId()).isEqualTo(3L);
        assertThat(hit.getType()).isEqualTo("ITEM_DISCOUNT");
    }

    @Test
    @DisplayName("QTY：满量换价按组数计算并封顶不超过商品金额")
    void qtyBundlePrice() {
        MktActivity bundle = act(1L, "QTY_BUNDLE_PRICE", "{\"qty\":2,\"bundlePrice\":30}");
        stubActivities(Collections.singletonList(bundle),
                itemsMap(1L, Collections.singletonList(item(1L, "PRODUCT", 1001L, null, null))));

        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req(item(1001L, 5, "20.00")));

        // 5 件 × 20 = 100；2 件 30（省 10）× 2 组 = 减 20 → 80.00
        assertThat(resp.getTotalAmount()).isEqualByComparingTo("100.00");
        assertThat(stepOf(resp, "QTY").getDiscount()).isEqualByComparingTo("20.00");
        assertThat(stepOf(resp, "QTY").getAfter()).isEqualByComparingTo("80.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("80.00");
    }

    @Test
    @DisplayName("QTY：满 N 件折扣（第 N 件打折）按件数计算")
    void nthDiscount() {
        MktActivity nth = act(1L, "NTH_DISCOUNT", "{\"n\":2,\"discountRate\":0.5}");
        stubActivities(Collections.singletonList(nth),
                itemsMap(1L, Collections.singletonList(item(1L, "PRODUCT", 1001L, null, null))));

        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req(item(1001L, 4, "10.00")));

        // 4 件 × 10 = 40；每 2 件中第 2 件半价：10×0.5×2 = 10 → 30.00
        assertThat(stepOf(resp, "QTY").getDiscount()).isEqualByComparingTo("10.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("30.00");
    }

    @Test
    @DisplayName("QTY 满量赠：达到件数送赠品且不产生金额折扣")
    void qtyGift() {
        MktActivity gift = act(1L, "QTY_GIFT",
                "{\"qty\":2,\"giftItems\":[{\"productId\":2001,\"qty\":1}]}");
        stubActivities(Collections.singletonList(gift),
                itemsMap(1L, Collections.singletonList(item(1L, "PRODUCT", 1001L, null, null))));

        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req(item(1001L, 2, "30.00")));

        assertThat(resp.getGiftItems()).hasSize(1);
        assertThat(resp.getGiftItems().get(0).getProductId()).isEqualTo(2001L);
        assertThat(resp.getGiftItems().get(0).getQty()).isEqualTo(1);
        assertThat(resp.getGiftItems().get(0).getActivityId()).isEqualTo(1L);
        assertThat(stepOf(resp, "QTY").getDiscount()).isEqualByComparingTo("0.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("60.00");
        assertThat(resp.getInvolvedActivityIds()).contains(1L);
    }

    @Test
    @DisplayName("ORDER_FULL_GIFT / ORDER_FULL_AMOUNT_GIFT 达标赠礼，多档可同时命中")
    void fullGiftActivities() {
        MktActivity fullGift = act(1L, "ORDER_FULL_GIFT",
                "{\"thresholdAmount\":40,\"giftItems\":[{\"productId\":2001,\"qty\":2}]}");
        MktActivity amountGift = act(2L, "ORDER_FULL_AMOUNT_GIFT",
                "{\"thresholdAmount\":45,\"giftItems\":[{\"productId\":2002,\"qty\":1}]}");
        stubActivities(Arrays.asList(fullGift, amountGift),
                itemsMap(1L, Collections.emptyList(), 2L, Collections.emptyList()));

        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req(item(1001L, 1, "50.00")));

        assertThat(resp.getGiftItems()).hasSize(2);
        assertThat(resp.getGiftItems()).extracting(MarketingApiDtos.GiftItem::getProductId)
                .containsExactlyInAnyOrder(2001L, 2002L);
        assertThat(stepOf(resp, "FULL").getDiscount()).isEqualByComparingTo("0.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("50.00");
    }

    @Test
    @DisplayName("FULL：满减/满折互斥取最大优惠；金额打平取门槛更高者")
    void fullReducePicksLargestDiscountWithTieBreak() {
        stubActivities(Arrays.asList(
                        act(1L, "ORDER_FULL_REDUCE", "{\"thresholdAmount\":100,\"reduceAmount\":10}"),
                        act(2L, "ORDER_FULL_REDUCE", "{\"thresholdAmount\":80,\"reduceAmount\":15}"),
                        act(3L, "ORDER_FULL_REDUCE", "{\"thresholdAmount\":90,\"reduceAmount\":15}"),
                        act(4L, "ORDER_FULL_DISCOUNT", "{\"thresholdAmount\":50,\"discountRate\":0.85}")),
                itemsMap());

        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req(item(1001L, 1, "100.00")));

        // 满100减10 / 满80减15 / 满90减15 / 满50打85折(减15) → 同为 15.00，门槛最高(90)的 3 号中选
        assertThat(stepOf(resp, "FULL").getDiscount()).isEqualByComparingTo("15.00");
        assertThat(stepOf(resp, "FULL").getHits()).hasSize(1);
        assertThat(stepOf(resp, "FULL").getHits().get(0).getActivityId()).isEqualTo(3L);
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("85.00");
    }

    @Test
    @DisplayName("FULL：未达门槛不命中；满减金额封顶不超过订单金额")
    void fullReduceThresholdAndCap() {
        stubActivities(Arrays.asList(
                        act(1L, "ORDER_FULL_REDUCE", "{\"thresholdAmount\":200,\"reduceAmount\":30}"),
                        act(2L, "ORDER_FULL_REDUCE", "{\"thresholdAmount\":50,\"reduceAmount\":80}")),
                itemsMap());

        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req(item(1001L, 1, "60.00")));

        // 1 号未达门槛；2 号达标但 reduce 80 > 订单 60，封顶为 60 → 0.00
        assertThat(stepOf(resp, "FULL").getDiscount()).isEqualByComparingTo("60.00");
        assertThat(stepOf(resp, "FULL").getHits().get(0).getActivityId()).isEqualTo(2L);
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("0.00");
    }

    // ===================== ④ MEMBER / ⑦ POINTS =====================

    @Test
    @DisplayName("会员折扣：9 折仅作用于参与会员折扣的商品，不参与的跳过")
    void memberDiscountSkipsOptOutItem() {
        stubMember(5L, 500, 2);
        stubRules(rulesMap("MEMBER.DISCOUNT", "0.9", "POINT.MAX_DEDUCT_RATE", "0.5", "POINT.DEDUCT_PER_POINT", "0.01"));
        stubActivities(Collections.emptyList(), itemsMap());

        MarketingApiDtos.CalcItem a = item(1001L, 1, "100.00");
        MarketingApiDtos.CalcItem b = item(1002L, 1, "50.00");
        b.setJoinMemberDiscount(false);
        MarketingApiDtos.CalculateReq req = req(a, b);
        req.setMemberId(5L);
        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req);

        // 150.00 → 仅 100.00 打 9 折减 10.00 → 140.00
        assertThat(resp.getMemberDiscountRate()).isEqualByComparingTo("0.9");
        assertThat(resp.getMemberTierNo()).isEqualTo(2);
        assertThat(stepOf(resp, "MEMBER").getDiscount()).isEqualByComparingTo("10.00");
        assertThat(stepOf(resp, "MEMBER").getAfter()).isEqualByComparingTo("140.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("140.00");
        assertThat(resp.getPromoAmount()).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("积分抵扣：受可用积分与剩余金额×最大抵扣比例双重封顶")
    void pointsCappedByMaxDeductRate() {
        stubMember(5L, 10000, 1);
        stubRules(rulesMap("POINT.MAX_DEDUCT_RATE", "0.5", "POINT.DEDUCT_PER_POINT", "0.01"));
        stubActivities(Collections.emptyList(), itemsMap());

        MarketingApiDtos.CalculateReq req = req(item(1001L, 1, "100.00"));
        req.setMemberId(5L);
        req.setUsePoints(10000);
        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req);

        // 100×0.5=50 元为上限 → 5000 积分 → 抵扣 50.00 → 应付 50.00
        assertThat(resp.getUsedPoints()).isEqualTo(5000);
        assertThat(resp.getPointsAvailable()).isEqualTo(10000);
        assertThat(resp.getPointsAmount()).isEqualByComparingTo("50.00");
        assertThat(stepOf(resp, "POINTS").getDiscount()).isEqualByComparingTo("50.00");
        assertThat(stepOf(resp, "POINTS").getAfter()).isEqualByComparingTo("50.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("50.00");
        assertThat(stepOf(resp, "POINTS").getHits().get(0).getPoints()).isEqualTo(5000);
        assertThat(stepOf(resp, "POINTS").getHits().get(0).getRate()).isEqualTo("0.01");

        // 请求积分超过持有量 → 40906
        MarketingApiDtos.CalculateReq over = req(item(1001L, 1, "100.00"));
        over.setMemberId(5L);
        over.setUsePoints(20000);
        BizException ex = catchThrowableOfType(() -> calculateService.calculate(over), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.POINTS_NOT_ENOUGH.getCode());
    }

    // ===================== ⑥ COUPON =====================

    @Test
    @DisplayName("优惠券：门槛按满减后余额校验，达标后抵扣并参与可用券推荐过滤")
    void couponThresholdIsCheckedAfterFullReduce() {
        stubMember(5L, 0, 1);
        stubRules(Collections.emptyMap());
        MktActivity fullReduce = act(1L, "ORDER_FULL_REDUCE", "{\"thresholdAmount\":100,\"reduceAmount\":20}");
        stubActivities(Collections.singletonList(fullReduce), itemsMap());

        LocalDateTime now = LocalDateTime.now();
        MktCouponInstance coupon = coupon(9001L, 5L, "满90减30", "FIXED", "90.00", "30.00", now.minusDays(1), now.plusDays(1));
        doReturn(coupon).when(couponService).findInstance(TENANT, 9001L);
        doReturn(Collections.singletonList(coupon)).when(couponService).memberUnusedCoupons(anyLong(), anyLong(), any());

        // 100 → 满减 20 → 80；券门槛 90 不满足 → 40905
        MarketingApiDtos.CalculateReq req = req(item(1001L, 1, "100.00"));
        req.setMemberId(5L);
        req.setCouponInstanceId(9001L);
        BizException ex = catchThrowableOfType(() -> calculateService.calculate(req), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.COUPON_UNAVAILABLE.getCode());
        assertThat(ex.getMessage()).contains("未达到券使用门槛");

        // 门槛降到 80 → 可用，抵扣 30.00 → 应付 50.00
        coupon.setThresholdAmount(new BigDecimal("80.00"));
        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req);
        assertThat(stepOf(resp, "FULL").getAfter()).isEqualByComparingTo("80.00");
        assertThat(stepOf(resp, "COUPON").getBase()).isEqualByComparingTo("80.00");
        assertThat(stepOf(resp, "COUPON").getDiscount()).isEqualByComparingTo("30.00");
        assertThat(stepOf(resp, "COUPON").getAfter()).isEqualByComparingTo("50.00");
        assertThat(stepOf(resp, "COUPON").getHits().get(0).getInstanceId()).isEqualTo(9001L);
        assertThat(resp.getCouponAmount()).isEqualByComparingTo("30.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("50.00");
        // 已选券不再出现在推荐列表
        assertThat(resp.getAvailableCoupons()).isEmpty();
    }

    @Test
    @DisplayName("优惠券：非本会员 / 已使用 / 不在有效期 / 不适用门店均返回 40905")
    void couponInvalidReasons() {
        stubMember(5L, 0, 1);
        stubRules(Collections.emptyMap());
        stubActivities(Collections.emptyList(), itemsMap());
        LocalDateTime now = LocalDateTime.now();
        MktCouponInstance coupon = coupon(9002L, 5L, "无门槛减5", "NO_THRESHOLD", "0.00", "5.00", now.minusDays(1), now.plusDays(1));
        doReturn(coupon).when(couponService).findInstance(TENANT, 9002L);

        MarketingApiDtos.CalculateReq req = req(item(1001L, 1, "100.00"));
        req.setMemberId(5L);
        req.setCouponInstanceId(9002L);

        coupon.setMemberId(6L);
        assertBiz(() -> calculateService.calculate(req), ErrorCode.COUPON_UNAVAILABLE, "券不属于当前会员");

        coupon.setMemberId(5L);
        coupon.setStatus("USED");
        assertBiz(() -> calculateService.calculate(req), ErrorCode.COUPON_UNAVAILABLE, "券已使用/已锁定/已过期");

        coupon.setStatus("UNUSED");
        coupon.setValidTo(now.minusHours(1));
        assertBiz(() -> calculateService.calculate(req), ErrorCode.COUPON_UNAVAILABLE, "券不在有效期内");

        coupon.setValidTo(now.plusDays(1));
        coupon.setScopeType("STORE");
        coupon.setScopeId(999L);
        assertBiz(() -> calculateService.calculate(req), ErrorCode.COUPON_UNAVAILABLE, "券不适用于当前门店");

        // 未指定会员使用券
        MarketingApiDtos.CalculateReq noMember = req(item(1001L, 1, "100.00"));
        noMember.setCouponInstanceId(9002L);
        assertBiz(() -> calculateService.calculate(noMember), ErrorCode.COUPON_UNAVAILABLE, "使用优惠券需指定会员");
    }

    @Test
    @DisplayName("可用券推荐：过滤门槛不足/不适用门店，按抵扣金额倒序")
    void availableCouponsSortedAndFiltered() {
        stubMember(5L, 0, 1);
        stubRules(Collections.emptyMap());
        stubActivities(Collections.emptyList(), itemsMap());
        LocalDateTime now = LocalDateTime.now();

        MktCouponInstance c1 = coupon(101L, 5L, "满50减10", "FIXED", "50.00", "10.00", now.minusDays(1), now.plusDays(1));
        MktCouponInstance c2 = coupon(102L, 5L, "满200减50", "FIXED", "200.00", "50.00", now.minusDays(1), now.plusDays(1));
        MktCouponInstance c3 = coupon(103L, 5L, "无门槛减25", "NO_THRESHOLD", "0.00", "25.00", now.minusDays(1), now.plusDays(1));
        MktCouponInstance c4 = coupon(104L, 5L, "其他门店券", "NO_THRESHOLD", "0.00", "40.00", now.minusDays(1), now.plusDays(1));
        c4.setScopeType("STORE");
        c4.setScopeId(999L);
        doReturn(Arrays.asList(c1, c2, c3, c4)).when(couponService).memberUnusedCoupons(anyLong(), anyLong(), any());

        MarketingApiDtos.CalculateReq req = req(item(1001L, 1, "100.00"));
        req.setMemberId(5L);
        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req);

        // 100.00 门槛：c1(10) 与 c3(25) 可用；c2 门槛不足、c4 非本门店 → 过滤；按抵扣倒序
        assertThat(resp.getAvailableCoupons()).extracting(MarketingApiDtos.AvailableCoupon::getInstanceId)
                .containsExactly(103L, 101L);
        assertThat(resp.getAvailableCoupons().get(0).getDeduct()).isEqualByComparingTo("25.00");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("100.00");
    }

    // ===================== 降级 / 校验 / calcHash =====================

    @Test
    @DisplayName("会员服务不可用：无积分请求降级放行（degraded=true），积分抵扣请求 50301")
    void degradedWhenMemberServiceBusy() {
        when(memberFeignClient.getMember(5L, TENANT)).thenThrow(new BizException(ErrorCode.SERVICE_BUSY, "会员服务繁忙"));
        stubActivities(Collections.emptyList(), itemsMap());

        MarketingApiDtos.CalculateReq req = req(item(1001L, 1, "100.00"));
        req.setMemberId(5L);
        MarketingApiDtos.CalculateResp resp = calculateService.calculate(req);
        assertThat(resp.getDegraded()).isTrue();
        assertThat(resp.getMemberDiscountRate()).isEqualByComparingTo("1");
        assertThat(resp.getPayableAmount()).isEqualByComparingTo("100.00");

        MarketingApiDtos.CalculateReq withPoints = req(item(1001L, 1, "100.00"));
        withPoints.setMemberId(5L);
        withPoints.setUsePoints(100);
        BizException ex = catchThrowableOfType(() -> calculateService.calculate(withPoints), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
    }

    @Test
    @DisplayName("calcHash：相同请求通过，价格变化后携带旧 hash 触发 40904")
    void calcHashMismatchThrowsStateChanged() {
        stubActivities(Collections.emptyList(), itemsMap());

        MarketingApiDtos.CalculateReq first = req(item(1001L, 1, "100.00"));
        MarketingApiDtos.CalculateResp resp = calculateService.calculate(first);
        String hash = resp.getCalcHash();
        assertThat(hash).hasSize(64);

        MarketingApiDtos.CalculateReq same = req(item(1001L, 1, "100.00"));
        same.setCalcHash(hash);
        MarketingApiDtos.CalculateResp replay = calculateService.calculate(same);
        assertThat(replay.getCalcHash()).isEqualTo(hash);

        MarketingApiDtos.CalculateReq changed = req(item(1001L, 1, "101.00"));
        changed.setCalcHash(hash);
        BizException ex = catchThrowableOfType(() -> calculateService.calculate(changed), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(ex.getMessage()).contains("请重新试算");
    }

    @Test
    @DisplayName("基础参数校验：items 为空 / 总件数超 200 / 积分非法 / 无会员用积分")
    void requestValidation() {
        stubActivities(Collections.emptyList(), itemsMap());

        MarketingApiDtos.CalculateReq empty = req();
        assertBiz(() -> calculateService.calculate(empty), ErrorCode.BAD_REQUEST, "items");

        MarketingApiDtos.CalculateReq tooMany = req(item(1001L, 201, "1.00"));
        assertBiz(() -> calculateService.calculate(tooMany), ErrorCode.BAD_REQUEST, "200");

        MarketingApiDtos.CalculateReq negPoints = req(item(1001L, 1, "1.00"));
        negPoints.setMemberId(5L);
        negPoints.setUsePoints(-1);
        assertBiz(() -> calculateService.calculate(negPoints), ErrorCode.BAD_REQUEST, "usePoints 不能为负");

        MarketingApiDtos.CalculateReq noMember = req(item(1001L, 1, "1.00"));
        noMember.setUsePoints(10);
        assertBiz(() -> calculateService.calculate(noMember), ErrorCode.BAD_REQUEST, "使用积分抵扣需指定会员");
    }

    // ===================== 构造/断言工具 =====================

    private void stubActivities(List<MktActivity> acts, Map<Long, List<MktActivityItem>> itemsByAct) {
        when(activityService.activeActivities(TENANT, BRAND, STORE)).thenReturn(acts);
        for (MktActivity a : acts) {
            List<MktActivityItem> its = itemsByAct.get(a.getId());
            when(activityService.itemsOf(TENANT, a.getId())).thenReturn(its == null ? Collections.emptyList() : its);
        }
    }

    private void stubMember(long id, int points, int tierNo) {
        MemberApiDtos.MemberBrief brief = new MemberApiDtos.MemberBrief();
        brief.setId(id);
        brief.setPoints(points);
        brief.setTierNo(tierNo);
        when(memberFeignClient.getMember(id, TENANT)).thenReturn(brief);
    }

    private static Map<String, String> rulesMap(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private void stubRules(Map<String, String> values) {
        MemberApiDtos.EffectiveRules rules = new MemberApiDtos.EffectiveRules();
        Map<String, MemberApiDtos.RuleItem> map = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            MemberApiDtos.RuleItem ri = new MemberApiDtos.RuleItem();
            ri.setValue(e.getValue());
            map.put(e.getKey(), ri);
        }
        rules.setRules(map);
        when(memberFeignClient.effectiveRules(TENANT, STORE)).thenReturn(rules);
    }

    private static MktActivity act(long id, String type, String ruleJson) {
        MktActivity a = new MktActivity();
        a.setId(id);
        a.setTenantId(TENANT);
        a.setName(type + "-" + id);
        a.setActivityType(type);
        a.setRuleJson(ruleJson);
        a.setScopeType("TENANT");
        a.setScopeId(TENANT);
        a.setStatus("ENABLED");
        a.setUpdatedAt(LocalDateTime.of(2026, 12, 1, 0, 0));
        return a;
    }

    private static MktActivityItem item(long activityId, String itemType, Long itemId, String activityPrice, String discountRate) {
        MktActivityItem it = new MktActivityItem();
        it.setActivityId(activityId);
        it.setTenantId(TENANT);
        it.setItemType(itemType);
        it.setItemId(itemId);
        if (activityPrice != null) it.setActivityPrice(new BigDecimal(activityPrice));
        if (discountRate != null) it.setDiscountRate(new BigDecimal(discountRate));
        return it;
    }

    private static MarketingApiDtos.CalcItem item(long productId, int qty, String unitPrice) {
        MarketingApiDtos.CalcItem ci = new MarketingApiDtos.CalcItem();
        ci.setProductId(productId);
        ci.setQty(qty);
        ci.setUnitPrice(new BigDecimal(unitPrice));
        return ci;
    }

    private static MarketingApiDtos.CalculateReq req(MarketingApiDtos.CalcItem... items) {
        MarketingApiDtos.CalculateReq r = new MarketingApiDtos.CalculateReq();
        r.setTenantId(TENANT);
        r.setStoreId(STORE);
        r.setBrandId(BRAND);
        r.setItems(new ArrayList<>(Arrays.asList(items)));
        return r;
    }

    private static MktCouponInstance coupon(long id, long memberId, String name, String type,
                                            String threshold, String discount, LocalDateTime from, LocalDateTime to) {
        MktCouponInstance c = new MktCouponInstance();
        c.setId(id);
        c.setTenantId(TENANT);
        c.setActivityId(id);
        c.setMemberId(memberId);
        c.setName(name);
        c.setCouponType(type);
        c.setThresholdAmount(new BigDecimal(threshold));
        c.setDiscountAmount(new BigDecimal(discount));
        c.setScopeType("TENANT");
        c.setScopeId(TENANT);
        c.setValidFrom(from);
        c.setValidTo(to);
        c.setStatus("UNUSED");
        return c;
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, List<MktActivityItem>> itemsMap(Object... kv) {
        Map<Long, List<MktActivityItem>> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((Long) kv[i], (List<MktActivityItem>) kv[i + 1]);
        }
        return m;
    }

    private static MarketingApiDtos.Step stepOf(MarketingApiDtos.CalculateResp resp, String stage) {
        return resp.getSteps().stream().filter(s -> stage.equals(s.getStage())).findFirst()
                .orElseThrow(() -> new AssertionError("缺少步骤 " + stage));
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable,
                                  ErrorCode code, String msgPart) {
        BizException ex = catchThrowableOfType(callable, BizException.class);
        assertThat(ex).as("应抛出 BizException").isNotNull();
        assertThat(ex.getCode()).isEqualTo(code.getCode());
        if (msgPart != null) assertThat(ex.getMessage()).contains(msgPart);
    }
}
