package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CouponDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import com.restaurant.saas.marketing.service.ActivityService;
import com.restaurant.saas.marketing.service.CouponService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 券模板 / 券实例 / 发券 / 转赠 / 券包（均落 mkt_activity，type=COUPON 或 COUPON_PACK）。 */
@RestController
@RequestMapping("/api/marketing")
public class CouponController {

    private final CouponService couponService;
    private final ActivityService activityService;

    public CouponController(CouponService couponService, ActivityService activityService) {
        this.couponService = couponService;
        this.activityService = activityService;
    }

    // ===== 券模板 =====

    @GetMapping("/coupon-templates")
@RequiresPermission("marketing:coupon:list")
    public R<PageResult<ActivityDtos.ActivityVO>> templates(@RequestParam(defaultValue = "1") long pageNum,
                                                            @RequestParam(defaultValue = "10") long pageSize,
                                                            @RequestParam(required = false) String keyword,
                                                            @RequestParam(required = false) String status) {
        return R.ok(couponService.pageTemplates(UserContextHolder.require(), pageNum, pageSize, keyword, status));
    }

    @PostMapping("/coupon-templates")
@RequiresPermission("marketing:coupon:write")
    public R<ActivityDtos.ActivityVO> createTemplate(@RequestBody CouponDtos.CouponTemplateReq req) {
        return R.ok(couponService.createTemplate(UserContextHolder.require(), req));
    }

    @PutMapping("/coupon-templates/{id}")
@RequiresPermission("marketing:coupon:write")
    public R<ActivityDtos.ActivityVO> updateTemplate(@PathVariable("id") Long id,
                                                     @RequestBody CouponDtos.CouponTemplateReq req) {
        return R.ok(couponService.updateTemplate(UserContextHolder.require(), id, req));
    }

    @PutMapping("/coupon-templates/{id}/status")
@RequiresPermission("marketing:coupon:write")
    public R<ActivityDtos.ActivityVO> updateTemplateStatus(@PathVariable("id") Long id,
                                                           @RequestBody ActivityDtos.StatusReq req) {
        return R.ok(couponService.updateTemplateStatus(UserContextHolder.require(), id,
                req == null ? null : req.getStatus()));
    }

    // ===== 券实例 =====

    @GetMapping("/coupon-instances")
@RequiresPermission("marketing:coupon:list")
    public R<PageResult<MktCouponInstance>> instances(@RequestParam(defaultValue = "1") long pageNum,
                                                      @RequestParam(defaultValue = "10") long pageSize,
                                                      @RequestParam(required = false) Long memberId,
                                                      @RequestParam(required = false) Long activityId,
                                                      @RequestParam(required = false) String status) {
        return R.ok(couponService.pageInstances(UserContextHolder.require(), pageNum, pageSize,
                memberId, activityId, status));
    }

    // ===== 发券 / 转赠 =====

    @PostMapping("/coupons/grant")
@RequiresPermission("marketing:coupon:grant")
    public R<CouponDtos.GrantBatchVO> grant(@RequestBody CouponDtos.GrantRequest req) {
        return R.ok(couponService.grantBatch(UserContextHolder.require(), req));
    }

    @PostMapping("/coupons/{instanceId}/transfer")
@RequiresPermission("marketing:coupon:grant")
    public R<MktCouponInstance> transfer(@PathVariable("instanceId") Long instanceId,
                                         @RequestBody CouponDtos.TransferReq req) {
        return R.ok(couponService.transfer(UserContextHolder.require(), instanceId,
                req == null ? null : req.getToMemberId()));
    }

    // ===== 券包（mkt_activity type=COUPON_PACK + items COUPON） =====

    @GetMapping("/coupon-packs")
@RequiresPermission("marketing:coupon:list")
    public R<PageResult<ActivityDtos.ActivityVO>> packs(@RequestParam(defaultValue = "1") long pageNum,
                                                        @RequestParam(defaultValue = "10") long pageSize,
                                                        @RequestParam(required = false) String keyword,
                                                        @RequestParam(required = false) String status) {
        return R.ok(activityService.page(UserContextHolder.require(), pageNum, pageSize,
                "COUPON_PACK", status, keyword, null));
    }

    @PostMapping("/coupon-packs")
@RequiresPermission("marketing:coupon:write")
    public R<ActivityDtos.ActivityVO> createPack(@RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(activityService.create(UserContextHolder.require(), req, "COUPON_PACK"));
    }

    @PutMapping("/coupon-packs/{id}")
@RequiresPermission("marketing:coupon:write")
    public R<ActivityDtos.ActivityVO> updatePack(@PathVariable("id") Long id, @RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(activityService.update(UserContextHolder.require(), id, req));
    }

    @PostMapping("/coupon-packs/{id}/grant")
@RequiresPermission("marketing:coupon:grant")
    public R<List<com.restaurant.saas.api.marketing.MarketingApiDtos.GrantResp>> grantPack(
            @PathVariable("id") Long id, @RequestBody CouponDtos.PackGrantReq req) {
        if (req == null || req.getMemberId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "memberId 必填");
        }
        String bizNo = req.getBizNo() == null || req.getBizNo().trim().isEmpty()
                ? "PACK" + System.currentTimeMillis() : req.getBizNo().trim();
        return R.ok(couponService.grantPack(UserContextHolder.require(), id, req.getMemberId(), bizNo,
                UserContextHolder.require().getUserId()));
    }
}
