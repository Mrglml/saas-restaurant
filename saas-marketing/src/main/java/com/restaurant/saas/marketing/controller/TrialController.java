package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.OtherDtos;
import com.restaurant.saas.marketing.service.CalculateService;
import com.restaurant.saas.marketing.service.OrgLookupService;
import com.restaurant.saas.marketing.service.StatsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 后台试算预览与活动效果统计。 */
@RestController
@RequestMapping("/api/marketing")
public class TrialController {

    private final CalculateService calculateService;
    private final OrgLookupService orgLookup;
    private final StatsService statsService;
    private final ProductFeignClient productFeignClient;

    public TrialController(CalculateService calculateService, OrgLookupService orgLookup, StatsService statsService,
                           ProductFeignClient productFeignClient) {
        this.calculateService = calculateService;
        this.orgLookup = orgLookup;
        this.statsService = statsService;
        this.productFeignClient = productFeignClient;
    }

    /** 后台试算：items 只需 {productId, skuId, qty}；未带 unitPrice 时自动经 product 取门店生效价。 */
    @PostMapping("/trial-calculate")
@RequiresPermission("marketing:activity:list")
    public R<MarketingApiDtos.CalculateResp> trial(@RequestBody MarketingApiDtos.CalculateReq req) {
        if (req == null || req.getStoreId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        }
        UserContext ctx = UserContextHolder.require();
        OrgStoreDTO store = orgLookup.checkStoreAccess(ctx, req.getStoreId());
        req.setTenantId(ctx.getTenantId());
        req.setBrandId(store.getBrandId());
        if (req.getMemberId() == null) req.setMemberId(0L);
        req.setCalcHash(null);
        fillPricesIfNeeded(ctx.getTenantId(), req);
        return R.ok(calculateService.calculate(req));
    }

    private void fillPricesIfNeeded(Long tenantId, MarketingApiDtos.CalculateReq req) {
        List<MarketingApiDtos.CalcItem> items = req.getItems();
        if (items == null || items.isEmpty()) return;
        boolean needPrice = false;
        for (MarketingApiDtos.CalcItem it : items) {
            if (it == null || it.getProductId() == null || it.getQty() == null
                    || it.getQty() <= 0 || it.getQty() > 999) {
                throw new BizException(ErrorCode.BAD_REQUEST, "items 中 productId/qty(1~999) 非法");
            }
            if (it.getSkuId() == null) it.setSkuId(0L);
            if (it.getUnitPrice() == null) needPrice = true;
        }
        if (!needPrice) return;
        ProductApiDtos.PriceBatchReq preq = new ProductApiDtos.PriceBatchReq();
        preq.setTenantId(tenantId);
        preq.setStoreId(req.getStoreId());
        List<ProductApiDtos.Item> pis = new ArrayList<>();
        for (MarketingApiDtos.CalcItem it : items) {
            ProductApiDtos.Item pi = new ProductApiDtos.Item();
            pi.setProductId(it.getProductId());
            pi.setSkuId(it.getSkuId());
            pi.setQty(it.getQty());
            pis.add(pi);
        }
        preq.setItems(pis);
        List<ProductApiDtos.PriceItem> prices;
        try {
            prices = productFeignClient.priceBatch(preq);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (prices == null || prices.size() != items.size()) {
            throw new BizException(ErrorCode.SERVICE_BUSY, "商品价格服务返回异常");
        }
        for (int i = 0; i < items.size(); i++) {
            MarketingApiDtos.CalcItem it = items.get(i);
            ProductApiDtos.PriceItem p = prices.get(i);
            if (p == null || !Boolean.TRUE.equals(p.getSaleable())) {
                String reason = p == null || p.getReason() == null ? "商品不可售" : p.getReason();
                if (reason.contains("库存")) {
                    throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "商品 " + it.getProductId() + " " + reason);
                }
                throw new BizException(ErrorCode.PRODUCT_NOT_SALEABLE, "商品 " + it.getProductId() + " 不可售: " + reason);
            }
            if (it.getUnitPrice() == null) it.setUnitPrice(p.getEffectivePrice());
            if (it.getCategoryId() == null) it.setCategoryId(p.getCategoryId());
            if (it.getProductName() == null) it.setProductName(p.getProductName());
            if (it.getSpec() == null) it.setSpec(p.getSpec());
            if (it.getUnit() == null) it.setUnit(p.getUnit());
            if (it.getJoinMemberDiscount() == null) it.setJoinMemberDiscount(p.getJoinMemberDiscount());
        }
    }

    @GetMapping("/stats/activity")
@RequiresPermission("marketing:stats:list")
    public R<List<OtherDtos.ActivityStatsVO>> stats(@RequestParam(required = false) Long activityId) {
        return R.ok(statsService.stats(UserContextHolder.require(), activityId));
    }

    /** 券与积分报表（券状态/发放渠道/近 7 日趋势 + 发奖积分与积分兑换）。 */
    @GetMapping("/stats/coupon-points")
@RequiresPermission("marketing:stats:list")
    public R<OtherDtos.CouponPointsReportVO> couponPointsReport() {
        return R.ok(statsService.couponPointsReport(UserContextHolder.require()));
    }
}
