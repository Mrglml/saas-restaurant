package com.restaurant.saas.marketing.internal;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktActivitySku;
import com.restaurant.saas.marketing.service.ActivityService;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.service.CalculateService;
import com.restaurant.saas.marketing.service.CouponService;
import com.restaurant.saas.marketing.service.RewardRevokeService;
import com.restaurant.saas.marketing.service.RewardService;
import com.restaurant.saas.marketing.service.SeckillService;
import com.restaurant.saas.marketing.service.TopupService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/** 供 trade / pay 调用的内部接口（/internal/marketing/**，网关不转发）。 */
@RestController
@RequestMapping("/internal/marketing")
public class MarketingInternalController {

    private final CalculateService calculateService;
    private final CouponService couponService;
    private final RewardService rewardService;
    private final RewardRevokeService rewardRevokeService;
    private final TopupService topupService;
    private final SeckillService seckillService;
    private final ActivityService activityService;

    public MarketingInternalController(CalculateService calculateService, CouponService couponService,
                                       RewardService rewardService, RewardRevokeService rewardRevokeService, TopupService topupService,
                                       SeckillService seckillService, ActivityService activityService) {
        this.calculateService = calculateService;
        this.couponService = couponService;
        this.rewardService = rewardService;
        this.rewardRevokeService = rewardRevokeService;
        this.topupService = topupService;
        this.seckillService = seckillService;
        this.activityService = activityService;
    }

    @PostMapping("/calculate")
    public MarketingApiDtos.CalculateResp calculate(@RequestBody MarketingApiDtos.CalculateReq req) {
        return calculateService.calculate(req);
    }

    @PostMapping("/coupons/lock")
    public MarketingApiDtos.CouponOpResp lockCoupon(@RequestBody MarketingApiDtos.CouponOpReq req) {
        return couponService.lock(req);
    }

    @PostMapping("/coupons/release")
    public MarketingApiDtos.CouponOpResp releaseCoupon(@RequestBody MarketingApiDtos.CouponOpReq req) {
        return couponService.release(req);
    }

    @PostMapping("/coupons/use")
    public MarketingApiDtos.CouponOpResp useCoupon(@RequestBody MarketingApiDtos.CouponOpReq req) {
        return couponService.use(req);
    }

    @PostMapping("/coupons/grant")
    public MarketingApiDtos.GrantResp grantCoupon(@RequestBody MarketingApiDtos.GrantReq req) {
        if (req == null) throw new com.restaurant.saas.common.exception.BizException(
                com.restaurant.saas.common.result.ErrorCode.BAD_REQUEST, "请求体不能为空");
        return couponService.grantOne(req.getTenantId(), req.getActivityId(), req.getMemberId(),
                req.getGrantType(), req.getBizNo(), req.getOperatorId(), 1);
    }

    @PostMapping("/rewards/dispatch")
    public MarketingApiDtos.DispatchResp dispatch(@RequestBody MarketingApiDtos.DispatchReq req) {
        return rewardService.dispatch(req);
    }

    /** 退款追回活动奖励（积分/成长值按累计退款比例追回，幂等）。 */
    @PostMapping("/rewards/revoke")
    public MarketingApiDtos.RevokeResp revoke(@RequestBody MarketingApiDtos.RevokeReq req) {
        return rewardRevokeService.revoke(req);
    }

    @PostMapping("/topup/settle")
    public MarketingApiDtos.TopupSettleResp topupSettle(@RequestBody MarketingApiDtos.TopupSettleReq req) {
        return topupService.settle(req);
    }

    @PostMapping("/seckill/reserve")
    public MarketingApiDtos.SeckillResp seckillReserve(@RequestBody MarketingApiDtos.SeckillReq req) {
        return seckillService.reserve(req);
    }

    @PostMapping("/seckill/release")
    public void seckillRelease(@RequestBody MarketingApiDtos.SeckillReleaseReq req) {
        seckillService.release(req);
    }

    @GetMapping("/activities/{id}/snapshot")
    public MarketingApiDtos.ActivitySnapshot activitySnapshot(@PathVariable("id") Long id,
                                                              @RequestParam("tenantId") Long tenantId) {
        MktActivity a = activityService.requireActivity(tenantId, id);
        MarketingApiDtos.ActivitySnapshot snap = new MarketingApiDtos.ActivitySnapshot();
        snap.setId(a.getId());
        snap.setTenantId(a.getTenantId());
        snap.setName(a.getName());
        snap.setActivityType(a.getActivityType());
        snap.setScopeType(a.getScopeType());
        snap.setScopeId(a.getScopeId());
        snap.setRuleJson(a.getRuleJson());
        snap.setStatus(a.getStatus());
        snap.setStartTime(a.getStartTime());
        snap.setEndTime(a.getEndTime());
        List<MarketingApiDtos.ItemSnap> items = new ArrayList<>();
        for (MktActivityItem it : activityService.itemsOf(tenantId, id)) {
            MarketingApiDtos.ItemSnap s = new MarketingApiDtos.ItemSnap();
            s.setId(it.getId());
            s.setItemType(it.getItemType());
            s.setItemId(it.getItemId());
            s.setRefType(it.getRefType());
            s.setQty(it.getQty());
            s.setActivityPrice(it.getActivityPrice());
            s.setDiscountRate(it.getDiscountRate());
            s.setPointsPrice(it.getPointsPrice());
            s.setCashPrice(it.getCashPrice());
            s.setStockTotal(it.getStockTotal());
            s.setStockLeft(it.getStockLeft());
            s.setPerLimit(it.getPerLimit());
            items.add(s);
        }
        snap.setItems(items);
        List<MarketingApiDtos.SkuSnap> skus = new ArrayList<>();
        for (MktActivitySku sk : activityService.skusOf(tenantId, id)) {
            MarketingApiDtos.SkuSnap s = new MarketingApiDtos.SkuSnap();
            s.setId(sk.getId());
            s.setProductId(sk.getProductId());
            s.setSkuId(sk.getSkuId());
            s.setActivityPrice(sk.getActivityPrice());
            s.setStockTotal(sk.getStockTotal());
            s.setStockLeft(sk.getStockLeft());
            s.setPerLimit(sk.getPerLimit());
            skus.add(s);
        }
        snap.setSkus(skus);
        return snap;
    }

    /** 会员券只读查询（AI 客服查券/领券工具）：按租户 + 会员返回最近券实例与可用张数。 */
    @GetMapping("/members/{memberId}/coupons")
    public MarketingApiDtos.MemberCouponsResp memberCoupons(@PathVariable("memberId") Long memberId,
                                                            @RequestParam("tenantId") Long tenantId,
                                                            @RequestParam(value = "status", required = false) String status,
                                                            @RequestParam(value = "limit", defaultValue = "20") Integer limit) {
        int size = limit == null ? 20 : Math.min(Math.max(limit, 1), 50);
        PageResult<MktCouponInstance> page = couponService.pageInstancesByTenant(tenantId, 1, size, memberId, null, status);
        PageResult<MktCouponInstance> usable = couponService.pageInstancesByTenant(tenantId, 1, 1, memberId, null, "USABLE");
        MarketingApiDtos.MemberCouponsResp resp = new MarketingApiDtos.MemberCouponsResp();
        resp.setMemberId(memberId);
        resp.setTotal(page.getTotal());
        resp.setUsable(usable == null ? 0 : usable.getTotal());
        if (page.getList() != null) {
            for (MktCouponInstance c : page.getList()) {
                MarketingApiDtos.MemberCouponBrief b = new MarketingApiDtos.MemberCouponBrief();
                b.setInstanceId(c.getId());
                b.setActivityId(c.getActivityId());
                b.setName(c.getName());
                b.setCouponType(c.getCouponType());
                b.setThresholdAmount(c.getThresholdAmount());
                b.setDiscountAmount(c.getDiscountAmount());
                b.setDiscountRate(c.getDiscountRate());
                b.setScopeType(c.getScopeType());
                b.setScopeId(c.getScopeId());
                b.setStatus(c.getStatus());
                b.setValidFrom(c.getValidFrom());
                b.setValidTo(c.getValidTo());
                resp.getCoupons().add(b);
            }
        }
        return resp;
    }
}
