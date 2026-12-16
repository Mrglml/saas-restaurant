package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.entity.MktActivity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 储值充值优惠（P1）：本金入账 + 按 TOPUP_FIXED_GIFT / TOPUP_FULL_GIFT 规则赠送余额/积分/券。 */
@Service
public class TopupService {
    private static final Logger log = LoggerFactory.getLogger(TopupService.class);

    private final ActivityService activityService;
    private final CouponService couponService;
    private final MemberFeignClient memberFeignClient;
    private final OrgLookupService orgLookup;

    public TopupService(ActivityService activityService, CouponService couponService,
                        MemberFeignClient memberFeignClient, OrgLookupService orgLookup) {
        this.activityService = activityService;
        this.couponService = couponService;
        this.memberFeignClient = memberFeignClient;
        this.orgLookup = orgLookup;
    }

    /** 充值支付成功后结算（pay 同步调用）；payNo 幂等。 */
    public MarketingApiDtos.TopupSettleResp settle(MarketingApiDtos.TopupSettleReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || !StringUtils.hasText(req.getPayNo()) || req.getAmount() == null
                || req.getAmount().signum() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/payNo/amount(>0) 必填");
        }
        Long tenantId = req.getTenantId();
        Long memberId = req.getMemberId();
        String payNo = req.getPayNo().trim();
        BigDecimal amount = req.getAmount().setScale(2, RoundingMode.HALF_UP);

        // 1) 本金入账（bizType=TOPUP，bizNo=payNo 幂等）
        MemberApiDtos.BalanceReq principal = new MemberApiDtos.BalanceReq();
        principal.setTenantId(tenantId);
        principal.setMemberId(memberId);
        principal.setAmount(amount);
        principal.setBizType("TOPUP");
        principal.setBizNo(payNo);
        principal.setRemark("储值充值");
        MemberApiDtos.BalanceResult r;
        try {
            r = memberFeignClient.balanceAdd(principal);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        BigDecimal balance = r.getBalance();

        // 2) 计算赠送
        Long brandId = req.getBrandId();
        long storeId = req.getStoreId() == null ? 0L : req.getStoreId();
        if ((brandId == null || brandId <= 0) && storeId > 0) {
            try {
                OrgStoreDTO store = orgLookup.requireStore(tenantId, storeId);
                brandId = store.getBrandId();
            } catch (Exception e) {
                log.warn("topup 查询门店失败 storeId={}", storeId);
            }
        }
        Gift gift = bestGift(activityService.activeActivities(tenantId, brandId, storeId), amount);
        BigDecimal giftAmount = gift == null ? BigDecimal.ZERO.setScale(2) : gift.giftAmount;
        int giftPoints = gift == null ? 0 : gift.giftPoints;
        List<CouponRef> coupons = gift == null ? new ArrayList<>() : gift.coupons;

        // 3) 赠送余额（bizType=TOPUP_GIFT，bizNo=payNo-GIFT 幂等）
        if (giftAmount.signum() > 0) {
            MemberApiDtos.BalanceReq gb = new MemberApiDtos.BalanceReq();
            gb.setTenantId(tenantId);
            gb.setMemberId(memberId);
            gb.setAmount(giftAmount);
            gb.setBizType("TOPUP_GIFT");
            gb.setBizNo(payNo + "-GIFT");
            gb.setRemark("充值赠送");
            try {
                balance = memberFeignClient.balanceAdd(gb).getBalance();
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
        }
        // 4) 赠送积分
        if (giftPoints > 0) {
            MemberApiDtos.PointsChangeReq pr = new MemberApiDtos.PointsChangeReq();
            pr.setTenantId(tenantId);
            pr.setMemberId(memberId);
            pr.setDelta(giftPoints);
            pr.setBizType("ACTIVITY_REWARD");
            pr.setBizNo(payNo + "-PT");
            pr.setRemark("充值赠送积分");
            try {
                memberFeignClient.pointsChange(pr);
            } catch (Exception e) {
                log.warn("充值赠积分失败 payNo={}: {}", payNo, e.getMessage());
            }
        }
        // 5) 赠券
        List<Long> instanceIds = new ArrayList<>();
        int idx = 0;
        for (CouponRef c : coupons) {
            idx++;
            try {
                List<MarketingApiDtos.GrantResp> grants = couponService.grantQty(
                        tenantId, c.activityId, memberId, "TOPUP", payNo + "-C" + idx, 0L, c.qty);
                for (MarketingApiDtos.GrantResp g : grants) {
                    if (g.getInstanceId() != null) instanceIds.add(g.getInstanceId());
                }
            } catch (Exception e) {
                log.warn("充值赠券失败 payNo={} template={}: {}", payNo, c.activityId, e.getMessage());
            }
        }

        MarketingApiDtos.TopupSettleResp resp = new MarketingApiDtos.TopupSettleResp();
        resp.setMemberId(memberId);
        resp.setAmount(amount);
        resp.setGiftAmount(giftAmount);
        resp.setGiftPoints(giftPoints);
        resp.setCouponInstanceIds(instanceIds);
        resp.setBalance(balance);
        return resp;
    }

    private Gift bestGift(List<MktActivity> actives, BigDecimal amount) {
        Gift best = null;
        for (MktActivity a : actives) {
            JsonNode rule = activityService.parse(a.getRuleJson());
            if ("TOPUP_FIXED_GIFT".equals(a.getActivityType())) {
                JsonNode tiers = rule.get("tiers");
                if (tiers == null || !tiers.isArray()) continue;
                for (JsonNode t : tiers) {
                    BigDecimal pay = dec(t, "payAmount");
                    if (pay.compareTo(amount) != 0) continue;
                    Gift g = new Gift();
                    g.threshold = pay;
                    g.giftAmount = dec(t, "giftAmount");
                    g.giftPoints = t.path("giftPoints").asInt(0);
                    g.coupons = couponRefs(t.get("giftCoupons"));
                    if (better(g, best)) best = g;
                }
            } else if ("TOPUP_FULL_GIFT".equals(a.getActivityType())) {
                BigDecimal threshold = dec(rule, "thresholdAmount");
                if (threshold.signum() <= 0 || amount.compareTo(threshold) < 0) continue;
                Gift g = new Gift();
                g.threshold = threshold;
                g.giftAmount = dec(rule, "giftAmount");
                g.giftPoints = rule.path("giftPoints").asInt(0);
                g.coupons = couponRefs(rule.get("giftCoupons"));
                if (better(g, best)) best = g;
            }
        }
        return best;
    }

    private boolean better(Gift g, Gift best) {
        if (best == null) return true;
        int c = g.giftAmount.compareTo(best.giftAmount);
        if (c != 0) return c > 0;
        if (g.giftPoints != best.giftPoints) return g.giftPoints > best.giftPoints;
        return g.threshold.compareTo(best.threshold) > 0;
    }

    private List<CouponRef> couponRefs(JsonNode arr) {
        List<CouponRef> out = new ArrayList<>();
        if (arr == null || !arr.isArray()) return out;
        for (JsonNode n : arr) {
            long activityId = n.path("activityId").asLong(0);
            int qty = n.path("qty").asInt(1);
            if (activityId > 0 && qty > 0) {
                CouponRef c = new CouponRef();
                c.activityId = activityId;
                c.qty = qty;
                out.add(c);
            }
        }
        return out;
    }

    private BigDecimal dec(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return BigDecimal.ZERO;
        try {
            return node.get(field).isNumber() ? node.get(field).decimalValue()
                    : new BigDecimal(node.get(field).asText().trim());
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    private static class Gift {
        BigDecimal threshold = BigDecimal.ZERO;
        BigDecimal giftAmount = BigDecimal.ZERO;
        int giftPoints;
        List<CouponRef> coupons = new ArrayList<>();
    }

    private static class CouponRef {
        long activityId;
        int qty;
    }
}
