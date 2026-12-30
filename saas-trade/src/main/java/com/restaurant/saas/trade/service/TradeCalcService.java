package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 试算编排：product 取生效价/可售校验 → marketing 8 步试算（含 calcHash）。
 * 下单与 /api/trade/calculate 共用；下单时把 calcHash 传给 marketing 做一致性校验（不一致 40904）。
 */
@Service
public class TradeCalcService {

    private final OrgLookupService orgLookup;
    private final ProductFeignClient productFeignClient;
    private final MarketingFeignClient marketingFeignClient;

    public TradeCalcService(OrgLookupService orgLookup, ProductFeignClient productFeignClient,
                            MarketingFeignClient marketingFeignClient) {
        this.orgLookup = orgLookup;
        this.productFeignClient = productFeignClient;
        this.marketingFeignClient = marketingFeignClient;
    }

    /** 试算结果（下单流程同时需要商品价明细与营销试算响应）。 */
    public static class CalcOutcome {
        private OrgStoreDTO store;
        private List<ProductApiDtos.PriceItem> prices = new ArrayList<>();
        private MarketingApiDtos.CalculateResp resp;
        private TradeDtos.CalculateVO vo;

        public OrgStoreDTO getStore() { return store; }
        public void setStore(OrgStoreDTO store) { this.store = store; }
        public List<ProductApiDtos.PriceItem> getPrices() { return prices; }
        public void setPrices(List<ProductApiDtos.PriceItem> prices) { this.prices = prices; }
        public MarketingApiDtos.CalculateResp getResp() { return resp; }
        public void setResp(MarketingApiDtos.CalculateResp resp) { this.resp = resp; }
        public TradeDtos.CalculateVO getVo() { return vo; }
        public void setVo(TradeDtos.CalculateVO vo) { this.vo = vo; }
    }

    public CalcOutcome calc(Long tenantId, TradeDtos.CalculateReq req, String calcHash) {
        if (req == null || req.getStoreId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        }
        if (req.getUsePoints() != null && req.getUsePoints() < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "usePoints 不能为负");
        }
        validateItems(req.getItems());
        OrgStoreDTO store = orgLookup.requireOpen(tenantId, req.getStoreId());
        List<ProductApiDtos.PriceItem> prices = price(tenantId, req.getStoreId(), req.getItems(),req.isDineIn());
        long memberId = req.getMemberId() == null ? 0L : req.getMemberId();
        if (memberId < 0) throw new BizException(ErrorCode.BAD_REQUEST, "memberId 非法");

        MarketingApiDtos.CalculateReq creq = new MarketingApiDtos.CalculateReq();
        creq.setTenantId(tenantId);
        creq.setStoreId(req.getStoreId());
        creq.setBrandId(store.getBrandId() == null ? 0L : store.getBrandId());
        creq.setMemberId(memberId);
        creq.setCouponInstanceId(req.getCouponInstanceId());
        creq.setUsePoints(req.getUsePoints());
        creq.setCalcHash(calcHash);
        List<MarketingApiDtos.CalcItem> citems = new ArrayList<>();
        for (int i = 0; i < req.getItems().size(); i++) {
            TradeDtos.OrderItemReq item = req.getItems().get(i);
            ProductApiDtos.PriceItem p = prices.get(i);
            MarketingApiDtos.CalcItem ci = new MarketingApiDtos.CalcItem();
            ci.setProductId(p.getProductId());
            ci.setSkuId(p.getSkuId() == null ? 0L : p.getSkuId());
            ci.setCategoryId(p.getCategoryId());
            ci.setProductName(p.getProductName());
            ci.setSpec(p.getSpec());
            ci.setUnit(p.getUnit());
            ci.setQty(item.getQty());
            ci.setUnitPrice(p.getEffectivePrice());
            ci.setJoinMemberDiscount(p.getJoinMemberDiscount());
            citems.add(ci);
        }
        creq.setItems(citems);

        MarketingApiDtos.CalculateResp resp;
        try {
            resp = marketingFeignClient.calculate(creq);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (resp == null) throw new BizException(ErrorCode.SERVICE_BUSY, "营销试算服务无响应");

        TradeDtos.CalculateVO vo = new TradeDtos.CalculateVO();
        vo.setStoreId(req.getStoreId());
        vo.setBrandId(store.getBrandId() == null ? 0L : store.getBrandId());
        vo.setMemberId(memberId);
        List<TradeDtos.LineVO> lines = new ArrayList<>();
        for (ProductApiDtos.PriceItem p : prices) {
            TradeDtos.LineVO line = new TradeDtos.LineVO();
            line.setProductId(p.getProductId());
            line.setSkuId(p.getSkuId() == null ? 0L : p.getSkuId());
            line.setProductName(p.getProductName());
            line.setSpec(p.getSpec());
            line.setUnit(p.getUnit());
            line.setQty(p.getQty());
            BigDecimal unit = TradeSupport.scale2(p.getEffectivePrice());
            line.setUnitPrice(unit);
            line.setAmount(TradeSupport.scale2(unit.multiply(BigDecimal.valueOf(p.getQty()))));
            lines.add(line);
        }
        vo.setLines(lines);
        vo.setTotalAmount(resp.getTotalAmount());
        vo.setPromoAmount(resp.getPromoAmount());
        vo.setCouponAmount(resp.getCouponAmount());
        vo.setPointsAmount(resp.getPointsAmount());
        vo.setPayableAmount(resp.getPayableAmount());
        vo.setUsedPoints(resp.getUsedPoints());
        vo.setPointsAvailable(resp.getPointsAvailable());
        vo.setMemberDiscountRate(resp.getMemberDiscountRate());
        vo.setGiftItems(resp.getGiftItems());
        vo.setSteps(resp.getSteps());
        vo.setAvailableCoupons(resp.getAvailableCoupons());
        vo.setCalcHash(resp.getCalcHash());
        vo.setDegraded(resp.getDegraded());

        CalcOutcome outcome = new CalcOutcome();
        outcome.setStore(store);
        outcome.setPrices(prices);
        outcome.setResp(resp);
        outcome.setVo(vo);
        return outcome;
    }

    /** 批量取生效价并校验可售（库存不足 → 40901；下架/未铺货/不存在 → 40907）。 */
    public List<ProductApiDtos.PriceItem> price(Long tenantId, Long storeId, List<TradeDtos.OrderItemReq> items) {
        return price(tenantId,storeId,items,false);
    }

    private List<ProductApiDtos.PriceItem> price(Long tenantId,Long storeId,List<TradeDtos.OrderItemReq> items,boolean dineIn) {
        ProductApiDtos.PriceBatchReq preq = new ProductApiDtos.PriceBatchReq();
        preq.setDineIn(dineIn);
        preq.setTenantId(tenantId);
        preq.setStoreId(storeId);
        List<ProductApiDtos.Item> pitems = new ArrayList<>();
        for (TradeDtos.OrderItemReq it : items) {
            ProductApiDtos.Item pi = new ProductApiDtos.Item();
            pi.setProductId(it.getProductId());
            pi.setSkuId(it.getSkuId() == null ? 0L : it.getSkuId());
            pi.setQty(it.getQty());
            pi.setChoices(it.getChoices());
            pitems.add(pi);
        }
        preq.setItems(pitems);
        List<ProductApiDtos.PriceItem> prices;
        try {
            prices = productFeignClient.priceBatch(preq);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (prices == null || prices.size() != items.size()) {
            throw new BizException(ErrorCode.SERVICE_BUSY, "商品价格服务返回异常");
        }
        for (int i = 0; i < prices.size(); i++) {
            ProductApiDtos.PriceItem p = prices.get(i);
            Long pid = items.get(i).getProductId();
            if (p == null || !Boolean.TRUE.equals(p.getSaleable())) {
                String reason = p == null || p.getReason() == null ? "商品不可售" : p.getReason();
                if (reason.contains("库存")) {
                    throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "商品 " + pid + " " + reason);
                }
                throw new BizException(ErrorCode.PRODUCT_NOT_SALEABLE, "商品 " + pid + " 不可售: " + reason);
            }
            if (p.getEffectivePrice() == null) {
                throw new BizException(ErrorCode.PRODUCT_NOT_SALEABLE, "商品 " + pid + " 无有效价格");
            }
        }
        return prices;
    }

    public static void validateItems(List<TradeDtos.OrderItemReq> items) {
        if (items == null || items.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "items 不能为空");
        }
        int total = 0;
        for (TradeDtos.OrderItemReq it : items) {
            if (it == null || it.getProductId() == null || it.getQty() == null
                    || it.getQty() <= 0 || it.getQty() > 999) {
                throw new BizException(ErrorCode.BAD_REQUEST, "items 中 productId/qty(1~999) 非法");
            }
            if (it.getSkuId() == null) it.setSkuId(0L);
            total += it.getQty();
        }
        if (total > 200) throw new BizException(ErrorCode.BAD_REQUEST, "单次下单商品总件数不能超过 200");
    }
}
