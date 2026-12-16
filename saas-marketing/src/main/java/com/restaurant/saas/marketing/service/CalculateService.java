package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingApiDtos.StepHit;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 8 步试算引擎（docs/05 §4）：
 * ① ITEM_PRICE 商品促销价/折扣（取最低，促销价优先）→ ② QTY 商品满量（每商品最优 1 个）→ ③ COMBO（P2 预留）
 * → ④ MEMBER 会员折扣 → ⑤ FULL 满减/满折/满赠（互斥取最大/门槛最高 1 个）→ ⑥ COUPON 1 张（门槛按⑤后余额）
 * → ⑦ POINTS 积分抵扣（≤余额×MAX_DEDUCT_RATE）→ ⑧ 支付后发奖（不在试算内，由 RewardService 处理）。
 */
@Service
public class CalculateService {
    private static final Logger log = LoggerFactory.getLogger(CalculateService.class);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final Set<String> NEED_ITEMS = new HashSet<>(Arrays.asList(
            "ITEM_SPECIAL_PRICE", "ITEM_DISCOUNT", "QTY_BUNDLE_PRICE", "QTY_DISCOUNT", "QTY_REDUCE", "QTY_GIFT",
            "NTH_DISCOUNT", "NTH_REDUCE", "ORDER_FULL_GIFT"));

    private final ActivityService activityService;
    private final CouponService couponService;
    private final MemberFeignClient memberFeignClient;
    private final OrgLookupService orgLookup;

    public CalculateService(ActivityService activityService, CouponService couponService,
                            MemberFeignClient memberFeignClient, OrgLookupService orgLookup) {
        this.activityService = activityService;
        this.couponService = couponService;
        this.memberFeignClient = memberFeignClient;
        this.orgLookup = orgLookup;
    }

    public MarketingApiDtos.CalculateResp calculate(MarketingApiDtos.CalculateReq req) {
        validateReq(req);
        Long tenantId = req.getTenantId();
        Long storeId = req.getStoreId();
        Long brandId = req.getBrandId();
        if (brandId == null || brandId <= 0) {
            OrgStoreDTO store = orgLookup.requireStore(tenantId, storeId);
            brandId = store.getBrandId() == null ? 0L : store.getBrandId();
        }
        long memberId = req.getMemberId() == null ? 0L : req.getMemberId();
        int requestedPoints = req.getUsePoints() == null ? 0 : req.getUsePoints();
        if (requestedPoints < 0) throw new BizException(ErrorCode.BAD_REQUEST, "usePoints 不能为负");
        if (memberId == 0 && requestedPoints > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "使用积分抵扣需指定会员");
        }

        // ===== 会员与规则（member 不可用时降级：无积分下单可放行，积分抵扣请求拒绝） =====
        boolean degraded = false;
        MemberApiDtos.MemberBrief member = null;
        BigDecimal memberDiscountRate = BigDecimal.ONE;
        BigDecimal maxDeductRate = new BigDecimal("0.50");
        BigDecimal deductPerPoint = new BigDecimal("0.01");
        if (memberId > 0) {
            try {
                member = memberFeignClient.getMember(memberId, tenantId);
                if (member == null || member.getId() == null) throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
            } catch (BizException e) {
                if (e.getCode() == ErrorCode.SERVICE_BUSY.getCode()) {
                    if (requestedPoints > 0) throw new BizException(ErrorCode.SERVICE_BUSY, "会员服务不可用，暂时无法使用积分抵扣");
                    degraded = true;
                } else {
                    throw e;
                }
            }
            try {
                MemberApiDtos.EffectiveRules rules = memberFeignClient.effectiveRules(tenantId, storeId);
                if (rules != null && rules.getRules() != null) {
                    memberDiscountRate = ruleDec(rules, "MEMBER.DISCOUNT", memberDiscountRate);
                    maxDeductRate = ruleDec(rules, "POINT.MAX_DEDUCT_RATE", maxDeductRate);
                    deductPerPoint = ruleDec(rules, "POINT.DEDUCT_PER_POINT", deductPerPoint);
                }
            } catch (BizException e) {
                if (e.getCode() == ErrorCode.SERVICE_BUSY.getCode()) {
                    if (requestedPoints > 0) throw new BizException(ErrorCode.SERVICE_BUSY, "会员规则服务不可用，暂时无法使用积分抵扣");
                    degraded = true;
                } else {
                    throw e;
                }
            }
            if (memberDiscountRate == null || memberDiscountRate.compareTo(BigDecimal.ONE) > 0 || memberDiscountRate.signum() <= 0) {
                memberDiscountRate = BigDecimal.ONE;
            }
            if (maxDeductRate == null || maxDeductRate.signum() < 0) maxDeductRate = ZERO;
            if (deductPerPoint == null || deductPerPoint.signum() <= 0) deductPerPoint = new BigDecimal("0.01");
        }

        // ===== 活动与明细 =====
        List<MktActivity> actives = activityService.activeActivities(tenantId, brandId, storeId);
        Map<Long, List<MktActivityItem>> actItems = new HashMap<>();
        for (MktActivity a : actives) {
            if (NEED_ITEMS.contains(a.getActivityType())) {
                actItems.put(a.getId(), activityService.itemsOf(tenantId, a.getId()));
            }
        }

        // ===== 初始化明细状态 =====
        List<ItemState> states = new ArrayList<>();
        BigDecimal totalAmount = ZERO;
        int totalQty = 0;
        for (MarketingApiDtos.CalcItem in : req.getItems()) {
            ItemState st = new ItemState();
            st.in = in;
            st.qty = in.getQty();
            st.originPrice = scale2(in.getUnitPrice());
            st.promoUnitPrice = st.originPrice;
            st.afterItem = scale2(st.originPrice.multiply(BigDecimal.valueOf(st.qty)));
            totalAmount = totalAmount.add(st.afterItem);
            totalQty += st.qty;
            states.add(st);
        }
        if (totalQty > 200) throw new BizException(ErrorCode.BAD_REQUEST, "单次下单商品总件数不能超过 200");

        List<MarketingApiDtos.GiftItem> giftItems = new ArrayList<>();
        List<MarketingApiDtos.Step> steps = new ArrayList<>();
        Set<Long> involved = new LinkedHashSet<>();

        // ===== ① ITEM_PRICE =====
        Map<Long, StepHit> itemHits = new LinkedHashMap<>();
        for (ItemState st : states) {
            BigDecimal bestPrice = st.originPrice;
            MktActivity bestAct = null;
            String bestType = null;
            // 促销价优先
            for (MktActivity a : actives) {
                if (!"ITEM_SPECIAL_PRICE".equals(a.getActivityType())) continue;
                List<MktActivityItem> items = actItems.get(a.getId());
                if (!matches(items, st.in, true)) continue;
                for (MktActivityItem it : items) {
                    if (!isScopeType(it.getItemType()) || it.getActivityPrice() == null) continue;
                    if (!itemMatches(it, st.in)) continue;
                    BigDecimal p = scale2(it.getActivityPrice());
                    if (p.signum() <= 0) continue;
                    if (p.compareTo(bestPrice) < 0 || (p.compareTo(bestPrice) == 0 && bestType == null)) {
                        bestPrice = p;
                        bestAct = a;
                        bestType = "ITEM_SPECIAL_PRICE";
                    }
                }
            }
            // 商品折扣
            for (MktActivity a : actives) {
                if (!"ITEM_DISCOUNT".equals(a.getActivityType())) continue;
                List<MktActivityItem> items = actItems.get(a.getId());
                if (!matches(items, st.in, true)) continue;
                JsonNode rule = activityService.parse(a.getRuleJson());
                BigDecimal rate = ruleDec(rule, "discountRate", null);
                for (MktActivityItem it : items) {
                    if (!isScopeType(it.getItemType()) || !itemMatches(it, st.in)) continue;
                    BigDecimal r = it.getDiscountRate() != null ? it.getDiscountRate() : rate;
                    if (r == null || r.signum() <= 0 || r.compareTo(BigDecimal.ONE) >= 0) continue;
                    BigDecimal p = scale2(st.originPrice.multiply(r));
                    if (p.compareTo(bestPrice) < 0) {
                        bestPrice = p;
                        bestAct = a;
                        bestType = "ITEM_DISCOUNT";
                    }
                }
            }
            if (bestAct != null) {
                st.promoUnitPrice = bestPrice;
                st.afterItem = scale2(bestPrice.multiply(BigDecimal.valueOf(st.qty)));
                BigDecimal d = st.originPrice.subtract(bestPrice).multiply(BigDecimal.valueOf(st.qty));
                Long hitActId = bestAct.getId();
                StepHit hit = itemHits.get(hitActId);
                if (hit == null) {
                    hit = newHit(bestAct);
                    itemHits.put(hitActId, hit);
                }
                hit.setDiscountAmount(scale2((hit.getDiscountAmount() == null ? ZERO : hit.getDiscountAmount()).add(scale2(d))));
                involved.add(hitActId);
            }
        }
        BigDecimal itemPriceDiscount = totalAmount.subtract(sumStates(states, s -> s.afterItem));
        steps.add(step("ITEM_PRICE", totalAmount, itemPriceDiscount, new ArrayList<>(itemHits.values())));

        // ===== ② QTY（每商品最优 1 个） =====
        Map<Long, StepHit> qtyHits = new LinkedHashMap<>();
        BigDecimal beforeQty = sumStates(states, s -> s.afterItem);
        for (ItemState st : states) {
            if (st.qty < 2) {
                st.afterQty = st.afterItem;
                continue;
            }
            BigDecimal itemAmount = st.afterItem;
            BigDecimal bestDiscount = ZERO;
            MktActivity bestAct = null;
            MktActivity bestGiftAct = null;
            for (MktActivity a : actives) {
                String type = a.getActivityType();
                List<MktActivityItem> items = actItems.get(a.getId());
                if (!matches(items, st.in, true)) continue;
                JsonNode rule = activityService.parse(a.getRuleJson());
                BigDecimal price = st.promoUnitPrice;
                BigDecimal amount = itemAmount;
                BigDecimal d = ZERO;
                boolean matched = false;
                switch (type) {
                    case "QTY_BUNDLE_PRICE": {
                        int qty = rule.path("qty").asInt(0);
                        BigDecimal bundlePrice = ruleDec(rule, "bundlePrice", null);
                        if (qty >= 2 && bundlePrice != null && st.qty >= qty) {
                            int groups = st.qty / qty;
                            BigDecimal perGroupOrigin = scale2(price.multiply(BigDecimal.valueOf(qty)));
                            BigDecimal perGroupDiscount = perGroupOrigin.subtract(bundlePrice);
                            if (perGroupDiscount.signum() > 0) {
                                d = scale2(perGroupDiscount.multiply(BigDecimal.valueOf(groups)));
                                matched = true;
                            }
                        }
                        break;
                    }
                    case "QTY_DISCOUNT": {
                        int qty = rule.path("qty").asInt(0);
                        BigDecimal rate = ruleDec(rule, "discountRate", null);
                        if (qty >= 2 && rate != null && st.qty >= qty) {
                            d = scale2(amount.multiply(BigDecimal.ONE.subtract(rate)));
                            matched = true;
                        }
                        break;
                    }
                    case "QTY_REDUCE": {
                        int qty = rule.path("qty").asInt(0);
                        BigDecimal reduce = ruleDec(rule, "reduceAmount", null);
                        if (qty >= 2 && reduce != null && st.qty >= qty) {
                            int groups = st.qty / qty;
                            d = scale2(reduce.multiply(BigDecimal.valueOf(groups)));
                            matched = true;
                        }
                        break;
                    }
                    case "NTH_DISCOUNT": {
                        int n = rule.path("n").asInt(0);
                        BigDecimal rate = ruleDec(rule, "discountRate", null);
                        if (n >= 2 && rate != null && st.qty >= n) {
                            int units = st.qty / n;
                            d = scale2(price.multiply(BigDecimal.ONE.subtract(rate)).multiply(BigDecimal.valueOf(units)));
                            matched = true;
                        }
                        break;
                    }
                    case "NTH_REDUCE": {
                        int n = rule.path("n").asInt(0);
                        BigDecimal reduce = ruleDec(rule, "reduceAmount", null);
                        if (n >= 2 && reduce != null && st.qty >= n) {
                            int units = st.qty / n;
                            d = scale2(reduce.multiply(BigDecimal.valueOf(units)));
                            matched = true;
                        }
                        break;
                    }
                    case "QTY_GIFT": {
                        int qty = rule.path("qty").asInt(0);
                        if (qty >= 2 && st.qty >= qty) {
                            bestGiftAct = a;
                        }
                        break;
                    }
                    default:
                        break;
                }
                if (matched) {
                    if (d.compareTo(amount) > 0) d = amount;
                    if (d.compareTo(bestDiscount) > 0) {
                        bestDiscount = d;
                        bestAct = a;
                    }
                }
            }
            if (bestAct != null && bestDiscount.signum() > 0) {
                st.qtyDiscount = bestDiscount;
                st.afterQty = scale2(itemAmount.subtract(bestDiscount));
                Long hitActId = bestAct.getId();
                StepHit hit = qtyHits.get(hitActId);
                if (hit == null) {
                    hit = newHit(bestAct);
                    qtyHits.put(hitActId, hit);
                }
                hit.setDiscountAmount(scale2((hit.getDiscountAmount() == null ? ZERO : hit.getDiscountAmount()).add(bestDiscount)));
                involved.add(hitActId);
            } else {
                st.afterQty = itemAmount;
            }
            if (bestGiftAct != null) {
                addGiftsFromRule(bestGiftAct, giftItems, activityService.parse(bestGiftAct.getRuleJson()), "giftItems");
                Long giftActId = bestGiftAct.getId();
                StepHit hit = qtyHits.get(giftActId);
                if (hit == null) {
                    hit = newHit(bestGiftAct);
                    qtyHits.put(giftActId, hit);
                }
                if (hit.getDiscountAmount() == null) hit.setDiscountAmount(ZERO);
                involved.add(giftActId);
            }
        }
        BigDecimal qtyDiscount = beforeQty.subtract(sumStates(states, s -> s.afterQty));
        steps.add(step("QTY", beforeQty, qtyDiscount, new ArrayList<>(qtyHits.values())));

        // ===== ③ COMBO（P2 预留） =====
        BigDecimal beforeCombo = sumStates(states, s -> s.afterQty);
        steps.add(step("COMBO", beforeCombo, ZERO, new ArrayList<>()));

        // ===== ④ MEMBER =====
        BigDecimal beforeMember = beforeCombo;
        BigDecimal memberDiscountTotal = ZERO;
        List<StepHit> memberHits = new ArrayList<>();
        if (member != null && memberDiscountRate.compareTo(BigDecimal.ONE) < 0) {
            for (ItemState st : states) {
                if (!Boolean.FALSE.equals(st.in.getJoinMemberDiscount()) && st.afterQty.signum() > 0) {
                    BigDecimal d = scale2(st.afterQty.multiply(BigDecimal.ONE.subtract(memberDiscountRate)));
                    st.memberDiscount = d;
                    memberDiscountTotal = memberDiscountTotal.add(d);
                }
            }
            if (memberDiscountTotal.signum() > 0) {
                StepHit hit = new StepHit();
                hit.setRule("MEMBER.DISCOUNT");
                hit.setValue(memberDiscountRate.toPlainString());
                hit.setTitle("会员折扣");
                hit.setDiscountAmount(memberDiscountTotal);
                memberHits.add(hit);
            }
        }
        BigDecimal afterMemberTotal = beforeMember.subtract(memberDiscountTotal);
        steps.add(step("MEMBER", beforeMember, memberDiscountTotal, memberHits));

        // ===== ⑤ FULL（满减/满折/满赠，互斥取最大/门槛最高 1 个） =====
        List<FullCandidate> fullCandidates = new ArrayList<>();
        List<StepHit> fullHits = new ArrayList<>();
        for (MktActivity a : actives) {
            String type = a.getActivityType();
            JsonNode rule = activityService.parse(a.getRuleJson());
            switch (type) {
                case "ORDER_FULL_REDUCE": {
                    BigDecimal threshold = ruleDec(rule, "thresholdAmount", ZERO);
                    BigDecimal reduce = ruleDec(rule, "reduceAmount", ZERO);
                    if (threshold.signum() > 0 && afterMemberTotal.compareTo(threshold) >= 0 && reduce.signum() > 0) {
                        fullCandidates.add(new FullCandidate(a, threshold, reduce.min(afterMemberTotal)));
                    }
                    break;
                }
                case "ORDER_FULL_DISCOUNT": {
                    BigDecimal threshold = ruleDec(rule, "thresholdAmount", ZERO);
                    BigDecimal rate = ruleDec(rule, "discountRate", null);
                    if (threshold.signum() > 0 && rate != null && afterMemberTotal.compareTo(threshold) >= 0) {
                        BigDecimal d = scale2(afterMemberTotal.multiply(BigDecimal.ONE.subtract(rate)));
                        if (d.signum() > 0) fullCandidates.add(new FullCandidate(a, threshold, d));
                    }
                    break;
                }
                case "ORDER_FULL_GIFT":
                case "ORDER_FULL_AMOUNT_GIFT": {
                    BigDecimal threshold = ruleDec(rule, "thresholdAmount", ZERO);
                    if (threshold.signum() > 0 && afterMemberTotal.compareTo(threshold) >= 0) {
                        int before = giftItems.size();
                        addGiftsFromRule(a, giftItems, rule, "giftItems");
                        if ("ORDER_FULL_GIFT".equals(type)) {
                            List<MktActivityItem> items = actItems.get(a.getId());
                            if (items != null) {
                                for (MktActivityItem it : items) {
                                    if ("GIFT".equals(it.getItemType())) {
                                        giftItems.add(giftOf(it.getItemId(), it.getQty(), a));
                                    }
                                }
                            }
                        }
                        if (giftItems.size() > before) {
                            StepHit hit = newHit(a);
                            hit.setDiscountAmount(ZERO);
                            fullHits.add(hit);
                            involved.add(a.getId());
                        }
                    }
                    break;
                }
                default:
                    break;
            }
        }
        FullCandidate bestFull = null;
        if (!fullCandidates.isEmpty()) {
            fullCandidates.sort(Comparator
                    .comparing((FullCandidate c) -> c.discount).reversed()
                    .thenComparing((FullCandidate c) -> c.threshold, Comparator.reverseOrder())
                    .thenComparing(c -> c.activity.getId()));
            bestFull = fullCandidates.get(0);
            StepHit hit = newHit(bestFull.activity);
            hit.setDiscountAmount(bestFull.discount);
            fullHits.add(0, hit);
            involved.add(bestFull.activity.getId());
        }
        BigDecimal fullDiscount = bestFull == null ? ZERO : bestFull.discount;
        BigDecimal afterFull = afterMemberTotal.subtract(fullDiscount);
        steps.add(step("FULL", afterMemberTotal, fullDiscount, fullHits));

        // ===== ⑥ COUPON（1 张，门槛按⑤后余额） =====
        BigDecimal couponAmount = ZERO;
        List<StepHit> couponHits = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        MktCouponInstance usedCoupon = null;
        if (req.getCouponInstanceId() != null && req.getCouponInstanceId() > 0) {
            if (memberId == 0) throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "使用优惠券需指定会员");
            usedCoupon = couponService.findInstance(tenantId, req.getCouponInstanceId());
            if (usedCoupon == null) {
                throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "优惠券不存在");
            }
            if (!memberIdEquals(memberId, usedCoupon.getMemberId())) {
                throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券不属于当前会员");
            }
            if (!"UNUSED".equals(usedCoupon.getStatus())) {
                throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券已使用/已锁定/已过期");
            }
            if (now.isBefore(usedCoupon.getValidFrom()) || now.isAfter(usedCoupon.getValidTo())) {
                throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券不在有效期内");
            }
            boolean scopeOk = ("TENANT".equals(usedCoupon.getScopeType()) && tenantId.equals(usedCoupon.getScopeId()))
                    || ("STORE".equals(usedCoupon.getScopeType()) && storeId.equals(usedCoupon.getScopeId()));
            if (!scopeOk) throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券不适用于当前门店");
            BigDecimal threshold = usedCoupon.getThresholdAmount() == null ? ZERO : usedCoupon.getThresholdAmount();
            if (afterFull.compareTo(threshold) < 0) {
                throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "未达到券使用门槛（满 " + threshold.toPlainString() + " 元可用）");
            }
            couponAmount = couponService.deductOf(usedCoupon, afterFull);
            if (couponAmount.signum() <= 0) throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券无可抵扣金额");
            StepHit hit = new StepHit();
            hit.setInstanceId(usedCoupon.getId());
            hit.setActivityId(usedCoupon.getActivityId());
            hit.setType("COUPON");
            hit.setTitle(usedCoupon.getName());
            hit.setDiscountAmount(couponAmount);
            couponHits.add(hit);
        }
        BigDecimal afterCoupon = afterFull.subtract(couponAmount);
        steps.add(step("COUPON", afterFull, couponAmount, couponHits));

        List<MarketingApiDtos.AvailableCoupon> availableCoupons = new ArrayList<>();
        if (member != null) {
            for (MktCouponInstance c : couponService.memberUnusedCoupons(tenantId, memberId, now)) {
                if (usedCoupon != null && c.getId().equals(usedCoupon.getId())) continue;
                if (!couponService.usableForOrder(c, tenantId, storeId, now)) continue;
                BigDecimal th = c.getThresholdAmount() == null ? ZERO : c.getThresholdAmount();
                if (afterFull.compareTo(th) < 0) continue;
                BigDecimal d = couponService.deductOf(c, afterFull);
                if (d.signum() <= 0) continue;
                MarketingApiDtos.AvailableCoupon ac = new MarketingApiDtos.AvailableCoupon();
                ac.setInstanceId(c.getId());
                ac.setActivityId(c.getActivityId());
                ac.setTitle(c.getName());
                ac.setDeduct(d);
                availableCoupons.add(ac);
            }
            availableCoupons.sort(Comparator.comparing(MarketingApiDtos.AvailableCoupon::getDeduct).reversed()
                    .thenComparing(MarketingApiDtos.AvailableCoupon::getInstanceId));
            if (availableCoupons.size() > 20) availableCoupons = new ArrayList<>(availableCoupons.subList(0, 20));
        }

        // ===== ⑦ POINTS =====
        int pointsAvailable = member == null || member.getPoints() == null ? 0 : member.getPoints();
        BigDecimal pointsAmount = ZERO;
        int usedPoints = 0;
        List<StepHit> pointsHits = new ArrayList<>();
        if (requestedPoints > 0) {
            if (member == null) throw new BizException(ErrorCode.POINTS_NOT_ENOUGH, "会员积分不可用");
            if (requestedPoints > pointsAvailable) {
                throw new BizException(ErrorCode.POINTS_NOT_ENOUGH, "积分不足，当前可用 " + pointsAvailable);
            }
            int maxByAmount = afterCoupon.divide(deductPerPoint, 0, RoundingMode.FLOOR).intValue();
            BigDecimal maxAmountByRate = scale2(afterCoupon.multiply(maxDeductRate));
            int maxByRate = maxAmountByRate.divide(deductPerPoint, 0, RoundingMode.FLOOR).intValue();
            int effPoints = Math.min(requestedPoints, Math.min(maxByAmount, maxByRate));
            if (effPoints > 0) {
                pointsAmount = scale2(deductPerPoint.multiply(BigDecimal.valueOf(effPoints)));
                if (pointsAmount.compareTo(afterCoupon) > 0) pointsAmount = scale2(afterCoupon);
                usedPoints = effPoints;
                StepHit hit = new StepHit();
                hit.setPoints(effPoints);
                hit.setRate(deductPerPoint.toPlainString());
                hit.setRule("POINT.MAX_DEDUCT_RATE");
                hit.setValue(maxDeductRate.toPlainString());
                hit.setTitle("积分抵扣");
                hit.setDiscountAmount(pointsAmount);
                pointsHits.add(hit);
            }
        }
        steps.add(step("POINTS", afterCoupon, pointsAmount, pointsHits));

        BigDecimal payable = scale2(afterCoupon.subtract(pointsAmount));
        if (payable.signum() < 0) payable = ZERO;

        BigDecimal promoAmount = scale2(itemPriceDiscount.add(qtyDiscount).add(memberDiscountTotal).add(fullDiscount));

        // ===== calcHash =====
        String calcHash = buildCalcHash(req, involved, actives, memberDiscountRate, maxDeductRate, deductPerPoint);
        if (req.getCalcHash() != null && !req.getCalcHash().trim().isEmpty()
                && !req.getCalcHash().trim().equals(calcHash)) {
            throw new BizException(ErrorCode.STATE_CHANGED, "价格或活动已变化，请重新试算");
        }

        MarketingApiDtos.CalculateResp resp = new MarketingApiDtos.CalculateResp();
        resp.setTotalAmount(totalAmount);
        resp.setPromoAmount(promoAmount);
        resp.setCouponAmount(couponAmount);
        resp.setPointsAmount(pointsAmount);
        resp.setPayableAmount(payable);
        resp.setUsedPoints(usedPoints);
        resp.setPointsAvailable(pointsAvailable);
        resp.setMemberTierNo(member == null ? null : member.getTierNo());
        resp.setMemberDiscountRate(memberDiscountRate);
        resp.setGiftItems(giftItems);
        resp.setSteps(steps);
        resp.setAvailableCoupons(availableCoupons);
        resp.setInvolvedActivityIds(new ArrayList<>(involved));
        resp.setCalcHash(calcHash);
        resp.setDegraded(degraded);
        return resp;
    }

    // ===================== 内部结构/工具 =====================

    private static class ItemState {
        MarketingApiDtos.CalcItem in;
        int qty;
        BigDecimal originPrice;
        BigDecimal promoUnitPrice;
        BigDecimal afterItem;
        BigDecimal qtyDiscount = ZERO;
        BigDecimal afterQty;
        BigDecimal memberDiscount = ZERO;
    }

    private static class FullCandidate {
        final MktActivity activity;
        final BigDecimal threshold;
        final BigDecimal discount;

        FullCandidate(MktActivity activity, BigDecimal threshold, BigDecimal discount) {
            this.activity = activity;
            this.threshold = threshold;
            this.discount = discount;
        }
    }

    private interface AmountGetter {
        BigDecimal get(ItemState s);
    }

    private BigDecimal sumStates(List<ItemState> states, AmountGetter getter) {
        BigDecimal sum = ZERO;
        for (ItemState s : states) sum = sum.add(getter.get(s));
        return scale2(sum);
    }

    private MarketingApiDtos.Step step(String stage, BigDecimal base, BigDecimal discount, List<MarketingApiDtos.StepHit> hits) {
        BigDecimal b = scale2(base);
        BigDecimal d = scale2(discount);
        MarketingApiDtos.Step s = new MarketingApiDtos.Step();
        s.setStage(stage);
        s.setBase(b);
        s.setDiscount(d);
        s.setAfter(scale2(b.subtract(d)));
        s.setHits(hits);
        return s;
    }

    private MarketingApiDtos.StepHit newHit(MktActivity a) {
        MarketingApiDtos.StepHit hit = new MarketingApiDtos.StepHit();
        hit.setActivityId(a.getId());
        hit.setType(a.getActivityType());
        hit.setTitle(a.getName());
        return hit;
    }

    private boolean isScopeType(String itemType) {
        return "PRODUCT".equals(itemType) || "CATEGORY".equals(itemType) || "ALL".equals(itemType);
    }

    private boolean itemMatches(MktActivityItem it, MarketingApiDtos.CalcItem in) {
        String t = it.getItemType();
        if ("ALL".equals(t)) return true;
        if ("PRODUCT".equals(t)) return it.getItemId() != null && it.getItemId().equals(in.getProductId());
        if ("CATEGORY".equals(t)) return it.getItemId() != null && in.getCategoryId() != null
                && it.getItemId().equals(in.getCategoryId());
        return false;
    }

    /** 活动是否命中该商品；requireItems=true 时活动无明细视为不命中。 */
    private boolean matches(List<MktActivityItem> items, MarketingApiDtos.CalcItem in, boolean requireItems) {
        if (items == null || items.isEmpty()) return false;
        for (MktActivityItem it : items) {
            if (isScopeType(it.getItemType()) && itemMatches(it, in)) return true;
        }
        return false;
    }

    private void addGiftsFromRule(MktActivity a, List<MarketingApiDtos.GiftItem> gifts, JsonNode rule, String field) {
        JsonNode arr = rule.get(field);
        if (arr == null || !arr.isArray()) return;
        for (JsonNode g : arr) {
            if (!g.isObject()) continue;
            long pid = g.path("productId").asLong(0);
            int qty = g.path("qty").asInt(1);
            if (pid > 0 && qty > 0) gifts.add(giftOf(pid, qty, a));
        }
    }

    private MarketingApiDtos.GiftItem giftOf(Long productId, Integer qty, MktActivity a) {
        MarketingApiDtos.GiftItem g = new MarketingApiDtos.GiftItem();
        g.setProductId(productId);
        g.setQty(qty == null || qty < 1 ? 1 : qty);
        g.setActivityId(a.getId());
        g.setTitle(a.getName());
        return g;
    }

    private boolean memberIdEquals(long a, Long b) {
        return b != null && a == b;
    }

    private void validateReq(MarketingApiDtos.CalculateReq req) {
        if (req == null || req.getTenantId() == null || req.getStoreId() == null
                || req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/storeId/items 不能为空");
        }
        for (MarketingApiDtos.CalcItem it : req.getItems()) {
            if (it == null || it.getProductId() == null || it.getQty() == null
                    || it.getQty() <= 0 || it.getQty() > 999 || it.getUnitPrice() == null
                    || it.getUnitPrice().signum() < 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "items 中 productId/qty(1~999)/unitPrice 非法");
            }
        }
    }

    private BigDecimal ruleDec(MemberApiDtos.EffectiveRules rules, String key, BigDecimal def) {
        if (rules.getRules() == null || !rules.getRules().containsKey(key)) return def;
        MemberApiDtos.RuleItem item = rules.getRules().get(key);
        if (item == null || item.getValue() == null) return def;
        try {
            return new BigDecimal(item.getValue().trim());
        } catch (Exception e) {
            return def;
        }
    }

    private BigDecimal ruleDec(JsonNode rule, String field, BigDecimal def) {
        if (rule == null || !rule.has(field) || rule.get(field).isNull()) return def;
        JsonNode v = rule.get(field);
        try {
            return v.isNumber() ? v.decimalValue() : new BigDecimal(v.asText().trim());
        } catch (Exception e) {
            return def;
        }
    }

    private BigDecimal scale2(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private String buildCalcHash(MarketingApiDtos.CalculateReq req, Set<Long> involved, List<MktActivity> actives,
                                 BigDecimal discountRate, BigDecimal maxDeductRate, BigDecimal deductPerPoint) {
        List<String> itemParts = new ArrayList<>();
        for (MarketingApiDtos.CalcItem it : req.getItems()) {
            itemParts.add(it.getProductId() + ":" + (it.getSkuId() == null ? 0 : it.getSkuId()) + ":"
                    + it.getQty() + ":" + scale2(it.getUnitPrice()).toPlainString() + ":"
                    + (Boolean.FALSE.equals(it.getJoinMemberDiscount()) ? "0" : "1"));
        }
        Collections.sort(itemParts);
        Map<Long, MktActivity> actMap = new HashMap<>();
        for (MktActivity a : actives) actMap.put(a.getId(), a);
        List<String> actParts = new ArrayList<>();
        for (Long id : involved) {
            MktActivity a = actMap.get(id);
            if (a != null) {
                actParts.add(a.getId() + ":" + a.getActivityType() + ":"
                        + (a.getUpdatedAt() == null ? "" : a.getUpdatedAt().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)));
            }
        }
        Collections.sort(actParts);
        String raw = req.getTenantId() + "|" + req.getStoreId() + "|" + (req.getMemberId() == null ? 0 : req.getMemberId())
                + "|" + String.join(",", itemParts)
                + "|" + (req.getCouponInstanceId() == null ? 0 : req.getCouponInstanceId())
                + "|" + (req.getUsePoints() == null ? 0 : req.getUsePoints())
                + "|" + String.join(",", actParts)
                + "|r:" + discountRate.toPlainString() + ":" + maxDeductRate.toPlainString() + ":" + deductPerPoint.toPlainString();
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }
}
