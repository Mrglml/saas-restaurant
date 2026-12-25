package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktCouponGrantLog;
import com.restaurant.saas.marketing.entity.MktTopupRevoke;
import com.restaurant.saas.marketing.mapper.MktCouponGrantLogMapper;
import com.restaurant.saas.marketing.mapper.MktCouponInstanceMapper;
import com.restaurant.saas.marketing.mapper.MktTopupRevokeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 储值充值优惠（P1）：本金入账 + 按 TOPUP_FIXED_GIFT / TOPUP_FULL_GIFT 规则赠送余额/积分/券；退款按实际到账口径冲正。 */
@Service
public class TopupService {
    private static final Logger log = LoggerFactory.getLogger(TopupService.class);

    private final ActivityService activityService;
    private final CouponService couponService;
    private final MemberFeignClient memberFeignClient;
    private final OrgLookupService orgLookup;
    private final MktTopupRevokeMapper revokeMapper;
    private final MktCouponGrantLogMapper grantLogMapper;
    private final MktCouponInstanceMapper instanceMapper;

    public TopupService(ActivityService activityService, CouponService couponService,
                        MemberFeignClient memberFeignClient, OrgLookupService orgLookup,
                        MktTopupRevokeMapper revokeMapper, MktCouponGrantLogMapper grantLogMapper,
                        MktCouponInstanceMapper instanceMapper) {
        this.activityService = activityService;
        this.couponService = couponService;
        this.memberFeignClient = memberFeignClient;
        this.orgLookup = orgLookup;
        this.revokeMapper = revokeMapper;
        this.grantLogMapper = grantLogMapper;
        this.instanceMapper = instanceMapper;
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

    /**
     * 充值退款冲正（pay 在将退款单置 SUCCESS 前同步调用）：
     * 1) 按 refundNo 幂等（mkt_topup_revoke 唯一键），重复调用返回已冲正结果；
     * 2) 按原充值实际到账流水（本金 TOPUP / 赠金 TOPUP_GIFT / 赠积分 ACTIVITY_REWARD）冲回；
     * 3) 全额退款：冲回剩余本金 + 原赠金 + 原赠积分，并把该 payNo 下仍 UNUSED 的赠券置 EXPIRED（不动 LOCKED/USED）；
     * 4) 部分退款：本金按 refundAmount 冲回；赠金按累计退款/支付金额比例向下取整到分，赠积分按比例向下取整到整数，赠券不回收；
     * 5) 余额不足以冲回「本次本金 + 应冲赠金」时抛业务异常且不做任何扣减；赠积分不足时扣至 0 并记录实际扣减，不阻塞退款。
     */
    @Transactional
    public MarketingApiDtos.TopupRevokeResp revoke(MarketingApiDtos.TopupRevokeReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || !StringUtils.hasText(req.getPayNo()) || !StringUtils.hasText(req.getRefundNo())
                || req.getRefundAmount() == null || req.getRefundAmount().signum() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/payNo/refundNo/refundAmount(>0) 必填");
        }
        Long tenantId = req.getTenantId();
        Long memberId = req.getMemberId();
        String payNo = req.getPayNo().trim();
        String refundNo = req.getRefundNo().trim();
        BigDecimal refundAmount = req.getRefundAmount().setScale(2, RoundingMode.HALF_UP);
        if (refundAmount.signum() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "refundAmount 必须大于 0");
        }
        // 幂等：同一退款单已冲正过直接返回记录结果
        MktTopupRevoke existed = findRevoke(tenantId, refundNo);
        if (existed != null) return toRevokeResp(existed, true);

        MemberApiDtos.TopupSettlement st;
        try {
            st = memberFeignClient.topupSettlement(tenantId, memberId, payNo);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (st == null || !Boolean.TRUE.equals(st.getExists())) {
            // 无充值结算记录：直接成功（无需冲正）
            MarketingApiDtos.TopupRevokeResp resp = new MarketingApiDtos.TopupRevokeResp();
            resp.setMemberId(memberId);
            resp.setPrincipalReversed(BigDecimal.ZERO.setScale(2));
            resp.setGiftAmountReversed(BigDecimal.ZERO.setScale(2));
            resp.setGiftPointsReversed(0);
            resp.setRevokedCoupons(0);
            resp.setBalance(st == null ? null : st.getBalance());
            resp.setAlreadyReversed(false);
            return resp;
        }
        BigDecimal principal = nz(st.getPrincipal());
        BigDecimal originalGift = nz(st.getGiftAmount());
        int originalPoints = st.getGiftPoints() == null ? 0 : Math.max(st.getGiftPoints(), 0);
        BigDecimal payAmount = req.getPayAmount() != null && req.getPayAmount().signum() > 0
                ? req.getPayAmount().setScale(2, RoundingMode.HALF_UP)
                : (principal.signum() > 0 ? principal : refundAmount);

        // 同 payNo 历史冲正汇总（分次部分退款后再全额退时只补差额）
        List<MktTopupRevoke> history = revokeMapper.selectList(new LambdaQueryWrapper<MktTopupRevoke>()
                .eq(MktTopupRevoke::getTenantId, tenantId)
                .eq(MktTopupRevoke::getPayNo, payNo));
        BigDecimal priorPrincipal = BigDecimal.ZERO.setScale(2);
        BigDecimal priorGift = BigDecimal.ZERO.setScale(2);
        int priorPoints = 0;
        for (MktTopupRevoke h : history) {
            priorPrincipal = priorPrincipal.add(nz(h.getPrincipalReversed()));
            priorGift = priorGift.add(nz(h.getGiftAmountReversed()));
            priorPoints += h.getGiftPointsReversed() == null ? 0 : h.getGiftPointsReversed();
        }
        BigDecimal cumulativeRefunded = priorPrincipal.add(refundAmount);
        if (cumulativeRefunded.compareTo(payAmount) > 0) cumulativeRefunded = payAmount;
        boolean full = Boolean.TRUE.equals(req.getFullRefund()) || cumulativeRefunded.compareTo(payAmount) >= 0;

        BigDecimal principalRemain = principal.subtract(priorPrincipal).max(BigDecimal.ZERO);
        BigDecimal principalRevoke = refundAmount.min(principalRemain).setScale(2, RoundingMode.HALF_UP);
        BigDecimal targetGift;
        int targetPoints;
        if (full) {
            targetGift = originalGift;
            targetPoints = originalPoints;
        } else {
            targetGift = prorateAmount(originalGift, cumulativeRefunded, payAmount);
            targetPoints = prorateInt(originalPoints, cumulativeRefunded, payAmount);
        }
        BigDecimal giftRevoke = targetGift.subtract(priorGift).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        int pointsTargetDelta = Math.max(0, targetPoints - priorPoints);

        BigDecimal balance = st.getBalance() == null ? BigDecimal.ZERO.setScale(2) : nz(st.getBalance());
        BigDecimal balanceNeed = principalRevoke.add(giftRevoke).setScale(2, RoundingMode.HALF_UP);
        if (balanceNeed.signum() > 0 && balance.compareTo(balanceNeed) < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "余额不足以冲回充值本金与赠金（应冲回 "
                    + balanceNeed.toPlainString() + "，当前余额 " + balance.toPlainString() + "）");
        }

        BigDecimal balanceAfter = balance;
        if (principalRevoke.signum() > 0) {
            BigDecimal after = callBalanceAdd(tenantId, memberId, principalRevoke.negate(),
                    "TOPUP_REVOKE", refundNo + "-P", "充值退款冲回本金 payNo=" + payNo);
            if (after != null) balanceAfter = after;
        }
        if (giftRevoke.signum() > 0) {
            try {
                BigDecimal after = callBalanceAdd(tenantId, memberId, giftRevoke.negate(),
                        "TOPUP_GIFT_REVOKE", refundNo + "-G", "充值退款冲回赠金 payNo=" + payNo);
                if (after != null) balanceAfter = after;
            } catch (RuntimeException e) {
                // 预校验后并发余额变动导致赠金扣减失败：回补已扣本金后再抛出，避免半冲正
                if (principalRevoke.signum() > 0) {
                    try {
                        callBalanceAdd(tenantId, memberId, principalRevoke,
                                "TOPUP_REVOKE_COMPENSATE", refundNo + "-PC", "充值冲正失败回补本金 payNo=" + payNo);
                    } catch (RuntimeException ce) {
                        log.error("充值冲正失败回补本金失败 refundNo={} err={}", refundNo, ce.getMessage());
                    }
                }
                throw e;
            }
        }

        int pointsReversed = 0;
        if (pointsTargetDelta > 0) {
            pointsReversed = revokePoints(tenantId, memberId, pointsTargetDelta, refundNo + "-PT",
                    "充值退款冲回赠积分 payNo=" + payNo);
        }

        int revokedCoupons = 0;
        if (full) {
            List<MktCouponGrantLog> grants = grantLogMapper.selectList(new LambdaQueryWrapper<MktCouponGrantLog>()
                    .eq(MktCouponGrantLog::getTenantId, tenantId)
                    .eq(MktCouponGrantLog::getMemberId, memberId)
                    .eq(MktCouponGrantLog::getGrantType, "TOPUP")
                    .likeRight(MktCouponGrantLog::getBizNo, payNo + "-C"));
            Set<Long> ids = new LinkedHashSet<>();
            for (MktCouponGrantLog g : grants) {
                if (g.getInstanceId() != null && g.getInstanceId() > 0) ids.add(g.getInstanceId());
            }
            if (!ids.isEmpty()) {
                revokedCoupons = instanceMapper.invalidateUnused(tenantId, memberId, new ArrayList<>(ids));
            }
        }

        MktTopupRevoke rec = new MktTopupRevoke();
        rec.setTenantId(tenantId);
        rec.setMemberId(memberId);
        rec.setPayNo(payNo);
        rec.setRefundNo(refundNo);
        rec.setPrincipalReversed(principalRevoke);
        rec.setGiftAmountReversed(giftRevoke);
        rec.setGiftPointsReversed(pointsReversed);
        rec.setRevokedCoupons(revokedCoupons);
        rec.setBalanceAfter(balanceAfter);
        rec.setCreatedAt(LocalDateTime.now());
        try {
            revokeMapper.insert(rec);
        } catch (DuplicateKeyException dup) {
            MktTopupRevoke other = findRevoke(tenantId, refundNo);
            if (other != null) return toRevokeResp(other, true);
            throw dup;
        }
        return toRevokeResp(rec, false);
    }

    private MktTopupRevoke findRevoke(Long tenantId, String refundNo) {
        List<MktTopupRevoke> rows = revokeMapper.selectList(new LambdaQueryWrapper<MktTopupRevoke>()
                .eq(MktTopupRevoke::getTenantId, tenantId)
                .eq(MktTopupRevoke::getRefundNo, refundNo));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private MarketingApiDtos.TopupRevokeResp toRevokeResp(MktTopupRevoke r, boolean already) {
        MarketingApiDtos.TopupRevokeResp resp = new MarketingApiDtos.TopupRevokeResp();
        resp.setMemberId(r.getMemberId());
        resp.setPrincipalReversed(nz(r.getPrincipalReversed()));
        resp.setGiftAmountReversed(nz(r.getGiftAmountReversed()));
        resp.setGiftPointsReversed(r.getGiftPointsReversed() == null ? 0 : r.getGiftPointsReversed());
        resp.setRevokedCoupons(r.getRevokedCoupons() == null ? 0 : r.getRevokedCoupons());
        resp.setBalance(nz(r.getBalanceAfter()));
        resp.setAlreadyReversed(already);
        return resp;
    }

    private BigDecimal callBalanceAdd(Long tenantId, Long memberId, BigDecimal signedAmount,
                                      String bizType, String bizNo, String remark) {
        MemberApiDtos.BalanceReq br = new MemberApiDtos.BalanceReq();
        br.setTenantId(tenantId);
        br.setMemberId(memberId);
        br.setAmount(signedAmount);
        br.setBizType(bizType);
        br.setBizNo(bizNo);
        br.setRemark(remark);
        MemberApiDtos.BalanceResult r;
        try {
            r = memberFeignClient.balanceAdd(br);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        return r == null || r.getBalance() == null ? null : r.getBalance().setScale(2, RoundingMode.HALF_UP);
    }

    /** 赠积分冲回：目标超过当前积分时扣至 0，返回实际扣减积分；并发不足时按最新积分重试（最多 3 次）。 */
    private int revokePoints(Long tenantId, Long memberId, int target, String bizNo, String remark) {
        int reversed = 0;
        int remaining = target;
        for (int attempt = 0; attempt < 3 && remaining > 0; attempt++) {
            MemberApiDtos.MemberBrief m;
            try {
                m = memberFeignClient.getMember(memberId, tenantId);
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
            if (m == null || m.getId() == null) {
                throw new BizException(ErrorCode.NOT_FOUND, "会员不存在: " + memberId);
            }
            int current = m.getPoints() == null ? 0 : Math.max(m.getPoints(), 0);
            int actual = Math.min(remaining, current);
            if (actual <= 0) break;
            MemberApiDtos.PointsChangeReq pr = new MemberApiDtos.PointsChangeReq();
            pr.setTenantId(tenantId);
            pr.setMemberId(memberId);
            pr.setDelta(-actual);
            pr.setBizType("TOPUP_REVOKE");
            pr.setBizNo(bizNo);
            pr.setRemark(remark);
            try {
                memberFeignClient.pointsChange(pr);
                reversed += actual;
                remaining -= actual;
            } catch (Exception e) {
                BizException be = FeignErrorUtil.toBiz(e);
                if (be.getCode() != ErrorCode.POINTS_NOT_ENOUGH.getCode()) throw be;
                // 并发消费导致积分不足：重新读取余额后按实际可扣继续，不阻塞退款
            }
        }
        return reversed;
    }

    /** 比例金额向下取整到分（赠金）；part 为累计退款金额，whole 为支付金额。 */
    private BigDecimal prorateAmount(BigDecimal total, BigDecimal part, BigDecimal whole) {
        if (total.signum() <= 0 || whole.signum() <= 0) return BigDecimal.ZERO.setScale(2);
        return total.multiply(part).divide(whole, 2, RoundingMode.FLOOR);
    }

    /** 比例积分向下取整到整数（赠积分）。 */
    private int prorateInt(int total, BigDecimal part, BigDecimal whole) {
        if (total <= 0 || whole.signum() <= 0) return 0;
        return BigDecimal.valueOf(total).multiply(part).divide(whole, 0, RoundingMode.FLOOR).intValue();
    }

    private BigDecimal nz(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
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
