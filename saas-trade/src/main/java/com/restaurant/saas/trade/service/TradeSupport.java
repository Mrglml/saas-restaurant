package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeOrderItem;
import com.restaurant.saas.trade.entity.TradeOrderPromo;
import com.restaurant.saas.trade.mapper.TradeOrderItemMapper;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import com.restaurant.saas.trade.mapper.TradeOrderPromoMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/** order / seckill / group-buy 共用工具：单号、数据范围、支付单、资源释放补偿。 */
@Service
public class TradeSupport {
    private static final Logger log = LoggerFactory.getLogger(TradeSupport.class);
    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final AtomicInteger SEQ = new AtomicInteger(new Random().nextInt(9000) + 1000);
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final TradeOrderMapper orderMapper;
    private final TradeOrderItemMapper itemMapper;
    private final TradeOrderPromoMapper promoMapper;
    private final ProductFeignClient productFeignClient;
    private final MemberFeignClient memberFeignClient;
    private final MarketingFeignClient marketingFeignClient;
    private final PayFeignClient payFeignClient;
    private final OrgLookupService orgLookup;

    @Value("${saas.trade.order-expire-minutes:15}")
    private int expireMinutes;

    public TradeSupport(TradeOrderMapper orderMapper, TradeOrderItemMapper itemMapper, TradeOrderPromoMapper promoMapper,
                        ProductFeignClient productFeignClient, MemberFeignClient memberFeignClient,
                        MarketingFeignClient marketingFeignClient, PayFeignClient payFeignClient,
                        OrgLookupService orgLookup) {
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.promoMapper = promoMapper;
        this.productFeignClient = productFeignClient;
        this.memberFeignClient = memberFeignClient;
        this.marketingFeignClient = marketingFeignClient;
        this.payFeignClient = payFeignClient;
        this.orgLookup = orgLookup;
    }

    public int expireMinutes() {
        return expireMinutes <= 0 ? 15 : expireMinutes;
    }

    /** 订单号：O + yyyyMMddHHmmss + 4 位序号（如 O202612152330010001）。 */
    public String nextOrderNo() {
        int seq = SEQ.updateAndGet(v -> v >= 9999 ? 1 : v + 1);
        return "O" + LocalDateTime.now().format(NO_FMT) + String.format("%04d", seq);
    }

    /** 支付单号由订单号确定性派生（P + 同后缀），重放/关单无需额外存列。 */
    public String payNoOf(String orderNo) {
        if (!StringUtils.hasText(orderNo)) return "P";
        return "P" + (orderNo.startsWith("O") ? orderNo.substring(1) : orderNo);
    }

    public static BigDecimal scale2(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    public static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    public List<MarketingApiDtos.Step> parseSteps(String json) {
        if (json == null || json.trim().isEmpty()) return new ArrayList<>();
        try {
            return MAPPER.readValue(json, new TypeReference<List<MarketingApiDtos.Step>>() {});
        } catch (Exception e) {
            log.warn("解析 calc_steps_json 失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    public String payStatusOf(TradeOrder o) {
        if (o == null) return null;
        if ("CREATED".equals(o.getStatus())) return "INIT";
        if ("CLOSED".equals(o.getStatus())) return "CLOSED";
        return "SUCCESS";
    }

    // ===================== 查询 =====================

    public TradeOrder findByToken(Long tenantId, String token) {
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getTenantId, tenantId).eq(TradeOrder::getIdempotentToken, token)
                        .orderByDesc(TradeOrder::getId).last("LIMIT 1"))
                .stream().findFirst().orElse(null);
    }

    public TradeOrder findOrderByTenantNo(Long tenantId, String orderNo) {
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getTenantId, tenantId).eq(TradeOrder::getOrderNo, orderNo)
                        .orderByDesc(TradeOrder::getId).last("LIMIT 1"))
                .stream().findFirst().orElse(null);
    }

    public TradeOrder requireOrderByNo(Long tenantId, String orderNo) {
        TradeOrder o = findOrderByTenantNo(tenantId, orderNo);
        if (o == null) throw new BizException(ErrorCode.NOT_FOUND, "订单不存在: " + orderNo);
        return o;
    }

    /** 内部回调只带 orderNo（全局生成，时间戳+序号），不限定租户查询。 */
    public TradeOrder findOrderByNo(String orderNo) {
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getOrderNo, orderNo)
                        .orderByDesc(TradeOrder::getId).last("LIMIT 1"))
                .stream().findFirst().orElse(null);
    }

    public List<TradeOrderItem> itemsOf(Long orderId) {
        return itemMapper.selectList(new LambdaQueryWrapper<TradeOrderItem>()
                .eq(TradeOrderItem::getOrderId, orderId).orderByAsc(TradeOrderItem::getId));
    }

    public List<TradeOrderPromo> promosOf(Long orderId) {
        return promoMapper.selectList(new LambdaQueryWrapper<TradeOrderPromo>()
                .eq(TradeOrderPromo::getOrderId, orderId).orderByAsc(TradeOrderPromo::getId));
    }

    /** 订单数据范围：ALL 不限；BRAND 按 brand_id；STORE/CUSTOM 按 store_id 集合；其余按会员本人（userId == memberId）。 */
    public void checkAccess(UserContext ctx, TradeOrder o) {
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) return;
        if ("BRAND".equals(scope)) {
            if (ctx.getBrandId() != null && ctx.getBrandId().equals(o.getBrandId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() != null && ctx.getStoreIds().contains(o.getStoreId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if (ctx.getUserId() != null && o.getMemberId() != null && o.getMemberId() > 0
                && ctx.getUserId().equals(o.getMemberId())) {
            return;
        }
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    // ===================== 写路径数据范围（DEF-003） =====================

    /** 门店写/试算范围：ALL 放行；STORE/CUSTOM 要求 storeId ∈ storeIds；BRAND 要求门店属本品牌。越权 40301。 */
    public void assertStoreAccess(UserContext ctx, Long storeId) {
        if (storeId == null || storeId <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        }
        String scope = ctx == null ? null : ctx.getDataScope();
        if ("ALL".equals(scope)) return;
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() != null && ctx.getStoreIds().contains(storeId)) return;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if ("BRAND".equals(scope)) {
            OrgStoreDTO store = orgLookup.requireStore(ctx.getTenantId(), storeId);
            if (ctx.getBrandId() != null && ctx.getBrandId().equals(store.getBrandId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    /** 显式携带的 memberId 需在当前账号会员数据范围内（ALL 不限；BRAND 按品牌；STORE/CUSTOM 按注册门店）；缺省(<=0) 不做校验。 */
    public void assertMemberAccess(UserContext ctx, Long memberId) {
        if (memberId == null || memberId <= 0 || ctx == null) return;
        String scope = ctx.getDataScope();
        if (scope == null || "ALL".equals(scope)) return;
        if ("BRAND".equals(scope)) {
            if (ctx.getBrandId() == null) throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
            List<Long> allowed;
            try {
                allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), ctx.getBrandId(), null, 5000);
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
            if (allowed != null && allowed.contains(memberId)) return;
            throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
        }
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) {
                throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
            }
            List<Long> allowed;
            try {
                allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), null, ctx.getStoreIds(), 5000);
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
            if (allowed != null && allowed.contains(memberId)) return;
            throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
        }
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    /** 品牌范围校验（读取品牌维度资源如拼团快照时使用）。 */
    public void assertBrandAccess(UserContext ctx, Long brandId) {
        String scope = ctx == null ? null : ctx.getDataScope();
        if ("ALL".equals(scope)) return;
        if ("BRAND".equals(scope)) {
            if (brandId != null && ctx.getBrandId() != null && ctx.getBrandId().equals(brandId)) return;
        }
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    /**
     * 秒杀/拼团活动的适用门店范围必须覆盖下单门店：
     * TENANT/空 → 任意可访问门店；STORE → scopeId == storeId；BRAND → 门店 brandId == scopeId。
     */
    public void assertActivityCoversStore(MarketingApiDtos.ActivitySnapshot snap, Long storeId) {
        if (snap == null) return;
        String st = snap.getScopeType();
        if (!StringUtils.hasText(st) || "TENANT".equals(st)) return;
        if ("STORE".equals(st)) {
            if (storeId != null && storeId > 0 && storeId.equals(snap.getScopeId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "活动不适用于该门店");
        }
        if ("BRAND".equals(st)) {
            if (storeId == null || storeId <= 0) throw new BizException(ErrorCode.FORBIDDEN, "活动仅限指定品牌门店");
            OrgStoreDTO store = orgLookup.requireStore(snap.getTenantId(), storeId);
            if (snap.getScopeId() != null && snap.getScopeId().equals(store.getBrandId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "活动不适用于该门店");
        }
    }

    // ===================== 支付单 =====================

    public void ensurePayment(TradeOrder order) {
        PayApiDtos.PaymentCreateReq preq = new PayApiDtos.PaymentCreateReq();
        preq.setTenantId(order.getTenantId());
        preq.setPayNo(payNoOf(order.getOrderNo()));
        preq.setBizType("ORDER");
        preq.setBizNo(order.getOrderNo());
        preq.setAmount(scale2(order.getPayableAmount()));
        preq.setStoreId(order.getStoreId() == null ? 0L : order.getStoreId());
        preq.setMemberId(order.getMemberId() == null ? 0L : order.getMemberId());
        try {
            payFeignClient.createPayment(preq);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
    }

    public void closePaymentQuietly(Long tenantId, String payNo) {
        try {
            PayApiDtos.PaymentCreateReq preq = new PayApiDtos.PaymentCreateReq();
            preq.setTenantId(tenantId);
            preq.setPayNo(payNo);
            payFeignClient.closePayment(payNo, preq);
        } catch (Exception e) {
            log.warn("关闭支付单失败 payNo={} err={}", payNo, e.getMessage());
        }
    }

    public void closePaymentQuietly(TradeOrder o) {
        closePaymentQuietly(o.getTenantId(), payNoOf(o.getOrderNo()));
    }

    // ===================== 券 / 积分 / 库存 =====================

    public MarketingApiDtos.CouponOpReq couponOp(TradeOrder o, Long instanceId) {
        MarketingApiDtos.CouponOpReq op = new MarketingApiDtos.CouponOpReq();
        op.setTenantId(o.getTenantId());
        op.setInstanceId(instanceId);
        op.setOrderNo(o.getOrderNo());
        op.setMemberId(o.getMemberId());
        op.setTtlSeconds(expireMinutes() * 60);
        return op;
    }

    public void releasePointsQuietly(TradeOrder o) {
        if (o.getUsedPoints() == null || o.getUsedPoints() <= 0 || o.getMemberId() == null || o.getMemberId() <= 0) return;
        try {
            MemberApiDtos.PointsReq pr = new MemberApiDtos.PointsReq();
            pr.setTenantId(o.getTenantId());
            pr.setMemberId(o.getMemberId());
            pr.setPoints(o.getUsedPoints());
            pr.setBizNo(o.getOrderNo());
            pr.setRemark("取消订单返还积分");
            memberFeignClient.pointsRelease(pr);
        } catch (Exception e) {
            log.warn("返还积分失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
        }
    }

    public void refundPointsQuietly(TradeOrder o) {
        if (o.getUsedPoints() == null || o.getUsedPoints() <= 0 || o.getMemberId() == null || o.getMemberId() <= 0) return;
        try {
            MemberApiDtos.PointsReq pr = new MemberApiDtos.PointsReq();
            pr.setTenantId(o.getTenantId());
            pr.setMemberId(o.getMemberId());
            pr.setPoints(o.getUsedPoints());
            pr.setBizNo(o.getOrderNo());
            pr.setRemark("订单退款返还积分");
            memberFeignClient.pointsRefund(pr);
        } catch (Exception e) {
            log.warn("退款返还积分失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
        }
    }

    public void releaseCouponQuietly(TradeOrder o) {
        if (o.getCouponInstanceId() == null || o.getCouponInstanceId() <= 0) return;
        try {
            marketingFeignClient.releaseCoupon(couponOp(o, o.getCouponInstanceId()));
        } catch (Exception e) {
            log.warn("释放券失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
        }
    }

    public ProductApiDtos.StockOpReq stockReq(Long tenantId, Long storeId, String bizNo, List<TradeOrderItem> items) {
        ProductApiDtos.StockOpReq req = new ProductApiDtos.StockOpReq();
        req.setTenantId(tenantId);
        req.setStoreId(storeId);
        req.setBizNo(bizNo);
        List<ProductApiDtos.Item> its = new ArrayList<>();
        for (TradeOrderItem it : items) {
            ProductApiDtos.Item pi = new ProductApiDtos.Item();
            pi.setProductId(it.getProductId());
            pi.setSkuId(it.getSkuId() == null ? 0L : it.getSkuId());
            pi.setQty(it.getQty());
            its.add(pi);
        }
        req.setItems(its);
        return req;
    }

    /** 释放订单占用的库存：秒杀走营销秒杀库存回补；其余按门店库存回补（storeId<=0 跳过）。 */
    public void releaseStockQuietly(TradeOrder o, List<TradeOrderItem> items) {
        if (items == null || items.isEmpty()) return;
        if ("SECKILL".equals(o.getOrderType())) {
            if (o.getActivityId() != null && o.getActivityId() > 0) {
                try {
                    MarketingApiDtos.SeckillReleaseReq rel = new MarketingApiDtos.SeckillReleaseReq();
                    rel.setTenantId(o.getTenantId());
                    rel.setActivityId(o.getActivityId());
                    rel.setSkuId(items.get(0).getSkuId());
                    rel.setQty(sumQty(items));
                    rel.setBizNo(o.getOrderNo());
                    marketingFeignClient.releaseSeckill(rel);
                } catch (Exception e) {
                    log.warn("释放秒杀库存失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
                }
            }
            return;
        }
        if (o.getStoreId() == null || o.getStoreId() <= 0) return;
        try {
            productFeignClient.release(stockReq(o.getTenantId(), o.getStoreId(), o.getOrderNo(), items));
        } catch (Exception e) {
            log.warn("释放库存失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
        }
    }

    public void releaseStockQuietly(Long tenantId, Long storeId, String bizNo, Long productId, Integer qty) {
        if (storeId == null || storeId <= 0 || productId == null || qty == null || qty <= 0) return;
        try {
            ProductApiDtos.StockOpReq sreq = new ProductApiDtos.StockOpReq();
            sreq.setTenantId(tenantId);
            sreq.setStoreId(storeId);
            sreq.setBizNo(bizNo);
            ProductApiDtos.Item si = new ProductApiDtos.Item();
            si.setProductId(productId);
            si.setSkuId(0L);
            si.setQty(qty);
            List<ProductApiDtos.Item> its = new ArrayList<>();
            its.add(si);
            sreq.setItems(its);
            productFeignClient.release(sreq);
        } catch (Exception e) {
            log.warn("释放库存失败 bizNo={} err={}", bizNo, e.getMessage());
        }
    }

    public void releaseSeckillQuietly(Long tenantId, Long activityId, Long skuId, Integer qty, String bizNo) {
        try {
            MarketingApiDtos.SeckillReleaseReq rel = new MarketingApiDtos.SeckillReleaseReq();
            rel.setTenantId(tenantId);
            rel.setActivityId(activityId);
            rel.setSkuId(skuId);
            rel.setQty(qty);
            rel.setBizNo(bizNo);
            marketingFeignClient.releaseSeckill(rel);
        } catch (Exception e) {
            log.warn("释放秒杀库存失败 bizNo={} err={}", bizNo, e.getMessage());
        }
    }

    public static int sumQty(List<TradeOrderItem> items) {
        int s = 0;
        for (TradeOrderItem it : items) s += it.getQty() == null ? 0 : it.getQty();
        return s;
    }
}
