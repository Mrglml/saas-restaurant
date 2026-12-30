package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeOrderItem;
import com.restaurant.saas.trade.entity.TradeOrderPromo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 秒杀下单：marketing 预占秒杀库存（mkt_activity_sku，独立于门店日常库存）→ 建支付单 → 本地落单。
 * 取消/关单时 marketing 秒杀库存回补（bizNo=orderNo 幂等）。可选 Idempotency-Key 头做幂等重放。
 */
@Service
public class SeckillOrderService {
    private static final Logger log = LoggerFactory.getLogger(SeckillOrderService.class);

    private final TradeSupport support;
    private final OrderTxService txService;
    private final MarketingFeignClient marketingFeignClient;
    private final ProductFeignClient productFeignClient;
    private final PayFeignClient payFeignClient;

    public SeckillOrderService(TradeSupport support, OrderTxService txService, MarketingFeignClient marketingFeignClient,
                               ProductFeignClient productFeignClient, PayFeignClient payFeignClient) {
        this.support = support;
        this.txService = txService;
        this.marketingFeignClient = marketingFeignClient;
        this.productFeignClient = productFeignClient;
        this.payFeignClient = payFeignClient;
    }

    public TradeDtos.SeckillOrderVO seckillOrder(UserContext ctx, String idempotencyKey, TradeDtos.SeckillOrderReq req) {
        if (req == null || req.getActivityId() == null || req.getSkuId() == null || req.getQty() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "activityId/skuId/qty 必填");
        }
        if (req.getQty() <= 0 || req.getQty() > 999) {
            throw new BizException(ErrorCode.BAD_REQUEST, "qty(1~999) 非法");
        }
        Long tenantId = ctx.getTenantId();
        long memberId = req.getMemberId() != null && req.getMemberId() > 0 ? req.getMemberId()
                : (ctx.getUserId() == null ? 0L : ctx.getUserId());
        if (memberId <= 0) throw new BizException(ErrorCode.UNAUTHORIZED, "秒杀下单需登录会员");
        // 数据范围：会员、门店、活动适用门店三重校验（越权 40301）
        support.assertMemberAccess(ctx, req.getMemberId());
        MarketingApiDtos.ActivitySnapshot snap = requireSnapshot(tenantId, req.getActivityId());
        long storeId = resolveStoreId(ctx, snap, req.getStoreId());
        if (storeId > 0) {
            support.assertStoreAccess(ctx, storeId);
        } else if (!"ALL".equals(ctx.getDataScope())) {
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        support.assertActivityCoversStore(snap, storeId);
        String token = StringUtils.hasText(idempotencyKey) ? idempotencyKey.trim()
                : "SK-" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        if (token.length() > 64) throw new BizException(ErrorCode.BAD_REQUEST, "Idempotency-Key 长度不能超过 64");
        String reqHash = TradeSupport.sha256("SECKILL|" + req.getActivityId() + "|" + req.getSkuId() + "|"
                + req.getQty() + "|" + memberId + "|" + (req.getStoreId() == null ? 0 : req.getStoreId()));

        TradeOrder existing = support.findByToken(tenantId, token);
        if (existing != null) {
            return replay(existing, reqHash);
        }
        support.checkOpen(tenantId, storeId);

        String orderNo = support.nextOrderNo();
        LocalDateTime now = LocalDateTime.now();
        int expireMin = support.expireMinutes();

        // 1) 预占秒杀库存
        MarketingApiDtos.SeckillResp sr;
        try {
            MarketingApiDtos.SeckillReq sreq = new MarketingApiDtos.SeckillReq();
            sreq.setTenantId(tenantId);
            sreq.setActivityId(req.getActivityId());
            sreq.setSkuId(req.getSkuId());
            sreq.setQty(req.getQty());
            sreq.setMemberId(memberId);
            sreq.setBizNo(orderNo);
            sr = marketingFeignClient.reserveSeckill(sreq);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (sr == null) throw new BizException(ErrorCode.SERVICE_BUSY, "秒杀服务无响应");

        boolean reserved = true;
        boolean paymentCreated = false;
        boolean inserted = false;
        try {
            String productName = "秒杀商品#" + sr.getProductId();
            String spec = "";
            if (storeId > 0) {
                try {
                    ProductApiDtos.PriceBatchReq preq = new ProductApiDtos.PriceBatchReq();
                    preq.setTenantId(tenantId);
                    preq.setStoreId(storeId);
                    ProductApiDtos.Item pi = new ProductApiDtos.Item();
                    pi.setProductId(sr.getProductId());
                    pi.setSkuId(sr.getSkuId() == null ? 0L : sr.getSkuId());
                    pi.setQty(req.getQty());
                    preq.setItems(Collections.singletonList(pi));
                    List<ProductApiDtos.PriceItem> ps = productFeignClient.priceBatch(preq);
                    if (ps != null && !ps.isEmpty() && ps.get(0) != null) {
                        if (ps.get(0).getProductName() != null) productName = ps.get(0).getProductName();
                        if (ps.get(0).getSpec() != null) spec = ps.get(0).getSpec();
                    }
                } catch (Exception e) {
                    log.warn("查询秒杀商品信息失败 productId={} err={}", sr.getProductId(), e.getMessage());
                }
            }
            BigDecimal price = TradeSupport.scale2(sr.getActivityPrice());
            BigDecimal payable = TradeSupport.scale2(price.multiply(BigDecimal.valueOf(req.getQty())));
            LocalDateTime expireTime = now.plusMinutes(expireMin);

            MarketingApiDtos.StepHit hit = new MarketingApiDtos.StepHit();
            hit.setActivityId(sr.getActivityId());
            hit.setType("SECKILL");
            hit.setTitle("秒杀活动");
            hit.setDiscountAmount(TradeSupport.scale2(null));
            MarketingApiDtos.Step step = new MarketingApiDtos.Step();
            step.setStage("ITEM_PRICE");
            step.setBase(payable);
            step.setDiscount(TradeSupport.scale2(null));
            step.setAfter(payable);
            step.setHits(Collections.singletonList(hit));
            List<MarketingApiDtos.Step> steps = new ArrayList<>();
            steps.add(step);

            TradeOrder order = new TradeOrder();
            order.setTenantId(tenantId);
            order.setOrderNo(orderNo);
            order.setIdempotentToken(token);
            order.setRequestHash(reqHash);
            order.setCalcHash(reqHash);
            order.setStoreId(storeId);
            order.setBrandId(0L);
            order.setMemberId(memberId);
            order.setOrderType("SECKILL");
            order.setActivityId(sr.getActivityId());
            order.setGroupId(0L);
            order.setStatus("CREATED");
            order.setTotalAmount(payable);
            order.setPromoAmount(TradeSupport.scale2(null));
            order.setCouponAmount(TradeSupport.scale2(null));
            order.setPointsAmount(TradeSupport.scale2(null));
            order.setPayableAmount(payable);
            order.setPaidAmount(TradeSupport.scale2(null));
            order.setCouponInstanceId(0L);
            order.setUsedPoints(0);
            order.setCalcStepsJson(JsonUtil.toJson(steps));
            order.setExpireTime(expireTime);
            order.setCloseReason("");
            order.setStockSettled(0);
            order.setMqPublished(0);
            order.setReleaseDone(0);
            order.setCreatedAt(now);
            order.setUpdatedAt(now);

            TradeOrderItem item = new TradeOrderItem();
            item.setTenantId(tenantId);
            item.setProductId(sr.getProductId());
            item.setSkuId(req.getSkuId());
            item.setProductName(TradeSupport.truncate(productName, 128));
            item.setSpec(TradeSupport.truncate(spec, 64));
            item.setUnitPrice(price);
            item.setPromoUnitPrice(price);
            item.setFinalUnitPrice(price);
            item.setQty(req.getQty());
            item.setAmount(payable);
            item.setIsGift(0);
            item.setJoinMemberDiscount(0);
            item.setCreatedAt(now);

            TradeOrderPromo promo = new TradeOrderPromo();
            promo.setTenantId(tenantId);
            promo.setPromoStage("ITEM_PRICE");
            promo.setPromoType("SECKILL");
            promo.setActivityId(sr.getActivityId());
            promo.setCouponInstanceId(0L);
            promo.setTitle("秒杀活动");
            promo.setDiscountAmount(TradeSupport.scale2(null));
            promo.setCreatedAt(now);

            // 2) 先建支付单（幂等），再落本地单
            PayApiDtos.PaymentCreateReq preq = new PayApiDtos.PaymentCreateReq();
            preq.setTenantId(tenantId);
            preq.setPayNo(support.payNoOf(orderNo));
            preq.setBizType("ORDER");
            preq.setBizNo(orderNo);
            preq.setAmount(payable);
            preq.setStoreId(storeId);
            preq.setMemberId(memberId);
            try {
                payFeignClient.createPayment(preq);
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
            paymentCreated = true;

            // 3) 本地落单（uk_order_idem 冲突说明并发同 token 已成功）
            try {
                txService.insertSeckillOrder(order, item, promo);
            } catch (DuplicateKeyException dup) {
                TradeOrder other = support.findByToken(tenantId, token);
                if (other != null) {
                    support.releaseSeckillQuietly(tenantId, sr.getActivityId(), req.getSkuId(), req.getQty(), orderNo);
                    support.closePaymentQuietly(tenantId, support.payNoOf(orderNo));
                    reserved = false;
                    paymentCreated = false;
                    return replay(other, reqHash);
                }
                throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "下单冲突，请重试");
            }
            inserted = true;
            TradeOrder saved = support.requireOrderByNo(tenantId, orderNo);
            return toSeckillVO(saved, sr.getStockLeft());
        } catch (RuntimeException e) {
            if (!inserted) {
                if (paymentCreated) support.closePaymentQuietly(tenantId, support.payNoOf(orderNo));
                if (reserved) support.releaseSeckillQuietly(tenantId, sr.getActivityId(), req.getSkuId(), req.getQty(), orderNo);
            }
            if (e instanceof BizException) throw (BizException) e;
            log.error("秒杀下单失败 orderNo={}", orderNo, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "秒杀下单失败，请稍后重试");
        }
    }

    private MarketingApiDtos.ActivitySnapshot requireSnapshot(Long tenantId, Long activityId) {
        MarketingApiDtos.ActivitySnapshot snap;
        try {
            snap = marketingFeignClient.activitySnapshot(activityId, tenantId);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (snap == null || snap.getId() == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "活动不存在: " + activityId);
        }
        return snap;
    }

    /** 门店解析：显式 storeId > 活动 STORE 范围 > 门店账号默认取本店第一个门店。 */
    private long resolveStoreId(UserContext ctx, MarketingApiDtos.ActivitySnapshot snap, Long reqStoreId) {
        if (reqStoreId != null && reqStoreId > 0) return reqStoreId;
        if ("STORE".equals(snap.getScopeType()) && snap.getScopeId() != null) return snap.getScopeId();
        String ds = ctx.getDataScope();
        if (("STORE".equals(ds) || "CUSTOM".equals(ds)) && ctx.getStoreIds() != null && !ctx.getStoreIds().isEmpty()) {
            return ctx.getStoreIds().get(0);
        }
        return 0L;
    }

    private TradeDtos.SeckillOrderVO replay(TradeOrder order, String reqHash) {
        if (!reqHash.equals(order.getRequestHash()) || !"SECKILL".equals(order.getOrderType())) {
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "幂等键已被其他请求使用");
        }
        if (order.getCalcHash() == null || order.getCalcHash().trim().isEmpty()) {
            throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "相同请求处理中，请稍后重试");
        }
        return toSeckillVO(order, null);
    }

    private TradeDtos.SeckillOrderVO toSeckillVO(TradeOrder o, Integer stockLeft) {
        TradeDtos.SeckillOrderVO vo = new TradeDtos.SeckillOrderVO();
        vo.setOrderNo(o.getOrderNo());
        vo.setStatus(o.getStatus());
        vo.setOrderType(o.getOrderType());
        vo.setActivityId(o.getActivityId());
        List<TradeOrderItem> items = support.itemsOf(o.getId());
        if (!items.isEmpty()) {
            TradeOrderItem it = items.get(0);
            vo.setSkuId(it.getSkuId());
            vo.setProductId(it.getProductId());
            vo.setQty(it.getQty());
            vo.setActivityPrice(it.getUnitPrice());
        }
        vo.setTotalAmount(o.getTotalAmount());
        vo.setPayableAmount(o.getPayableAmount());
        vo.setExpireTime(o.getExpireTime());
        vo.setPayNo(support.payNoOf(o.getOrderNo()));
        vo.setPayStatus(support.payStatusOf(o));
        vo.setStockLeft(stockLeft);
        vo.setSteps(support.parseSteps(o.getCalcStepsJson()));
        return vo;
    }
}
