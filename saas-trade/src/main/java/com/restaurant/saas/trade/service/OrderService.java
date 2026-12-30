package com.restaurant.saas.trade.service;

import com.restaurant.saas.trade.entity.TradeRefundRequest;
import com.restaurant.saas.trade.mapper.TradeRefundMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeOrderItem;
import com.restaurant.saas.trade.entity.TradeOrderPromo;
import com.restaurant.saas.trade.entity.TradeOrderReview;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import com.restaurant.saas.trade.mapper.TradeOrderReviewMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 普通订单：试算 → 锁券 → 扣积分 → 预扣库存 → 落单 → 建支付单；失败逆序补偿。
 * 取消/超时关单释放资源（release_done 幂等）；支付回调由 pay 驱动 orderPaid（CREATED→PAID 条件更新）。
 */
@Service
public class OrderService {
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final TradeOrderMapper orderMapper;
    private final OrderRefundLedger refundLedger;
    private final TradeRefundMapper refundMapper;
    private final TradeOrderReviewMapper reviewMapper;
    private final TradeCalcService calcService;
    private final TradeSupport support;
    private final OrderTxService txService;
    private final OrgLookupService orgLookup;
    private final ProductFeignClient productFeignClient;
    private final MarketingFeignClient marketingFeignClient;
    private final MemberFeignClient memberFeignClient;
    private final PayFeignClient payFeignClient;

    @Value("${saas.trade.order-expire-minutes:15}")
    private int orderExpireMinutes;
    @Value("${saas.trade.close-expired-enabled:true}")
    private boolean closeExpiredEnabled;

    public OrderService(TradeOrderMapper orderMapper, TradeOrderReviewMapper reviewMapper, TradeCalcService calcService,
                        TradeSupport support, OrderTxService txService, OrgLookupService orgLookup,
                        ProductFeignClient productFeignClient, MarketingFeignClient marketingFeignClient,
                        MemberFeignClient memberFeignClient, PayFeignClient payFeignClient,
                        OrderRefundLedger refundLedger, TradeRefundMapper refundMapper) {
        this.refundLedger = refundLedger;
        this.refundMapper = refundMapper;
        this.orderMapper = orderMapper;
        this.reviewMapper = reviewMapper;
        this.calcService = calcService;
        this.support = support;
        this.txService = txService;
        this.orgLookup = orgLookup;
        this.productFeignClient = productFeignClient;
        this.marketingFeignClient = marketingFeignClient;
        this.memberFeignClient = memberFeignClient;
        this.payFeignClient = payFeignClient;
    }

    // ===================== 试算 / 下单 =====================

    public TradeDtos.CalculateVO calculate(UserContext ctx, TradeDtos.CalculateReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        support.assertStoreAccess(ctx, req.getStoreId());
        support.assertMemberAccess(ctx, req.getMemberId());
        return calcService.calc(ctx.getTenantId(), req, null).getVo();
    }

    public TradeDtos.OrderCreateVO create(UserContext ctx, String idempotencyKey, TradeDtos.OrderCreateReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        if (!StringUtils.hasText(idempotencyKey)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请求头 Idempotency-Key 必填");
        }
        String token = idempotencyKey.trim();
        if (token.length() > 64) throw new BizException(ErrorCode.BAD_REQUEST, "Idempotency-Key 长度不能超过 64");
        if (req.getStoreId() == null) throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        support.assertStoreAccess(ctx, req.getStoreId());
        support.assertMemberAccess(ctx, req.getMemberId());
        return createInternal(ctx.getTenantId(), token, req, null);
    }

    /** 堂食（扫码点餐）下单元数据：桌台快照 + 人数 + 备注；普通订单为 null。 */
    public static class DineInMeta {
        private final Long tableId;
        private final String tableNo;
        private final int guestCount;
        private final String remark;
        String posRevision;

        public DineInMeta(Long tableId, String tableNo, Integer guestCount, String remark) {
            this.tableId = tableId == null ? 0L : tableId;
            this.tableNo = tableNo == null ? "" : tableNo;
            int gc = guestCount == null ? 1 : guestCount;
            if (gc < 1 || gc > 99) throw new BizException(ErrorCode.BAD_REQUEST, "就餐人数范围 1~99");
            this.guestCount = gc;
            String r = remark == null ? "" : remark.trim();
            if (r.length() > 200) throw new BizException(ErrorCode.BAD_REQUEST, "备注不能超过 200 字");
            this.remark = r;
        }
    }

    /**
     * C 端扫码点餐堂食下单：调用方已校验 C 会话（租户/门店/桌台），游客可直接下单（memberId=0）；
     * 游客不支持券/积分；其余计价、锁券、扣积分、预扣库存、幂等与普通订单完全一致。
     */
    public TradeDtos.OrderCreateVO createDineIn(Long tenantId, Long storeId, Long memberId, String idempotencyKey,
                                                DineInMeta meta, TradeDtos.OrderCreateReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        if (!StringUtils.hasText(idempotencyKey)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请求头 Idempotency-Key 必填");
        }
        String token = idempotencyKey.trim();
        if (token.length() > 64) throw new BizException(ErrorCode.BAD_REQUEST, "Idempotency-Key 长度不能超过 64");
        if (meta == null) throw new BizException(ErrorCode.BAD_REQUEST, "堂食桌台信息不能为空");
        req.setStoreId(storeId);
        long mid = memberId == null || memberId <= 0 ? 0L : memberId;
        req.setMemberId(mid);
        if (mid <= 0) {
            if (req.getCouponInstanceId() != null && req.getCouponInstanceId() > 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "游客下单不能使用优惠券，请先手机号入会");
            }
            if (req.getUsePoints() != null && req.getUsePoints() > 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "游客下单不能使用积分，请先手机号入会");
            }
            req.setCouponInstanceId(null);
            req.setUsePoints(0);
        }
        return createInternal(tenantId, token, req, meta);
    }

    private TradeDtos.OrderCreateVO createInternal(Long tenantId, String token, TradeDtos.OrderCreateReq req,
                                                   DineInMeta meta) {
        if (req.getStoreId() == null) throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        TradeCalcService.validateItems(req.getItems());
        long memberId = req.getMemberId() == null ? 0L : req.getMemberId();
        if (memberId < 0) throw new BizException(ErrorCode.BAD_REQUEST, "memberId 非法");
        String reqHash = requestHash(req, meta);

        TradeOrder existing = support.findByToken(tenantId, token);
        if (existing != null) {
            return replay(existing, reqHash);
        }
        OrgStoreDTO store = orgLookup.requireOpen(tenantId, req.getStoreId());
        String orderNo = support.nextOrderNo();
        LocalDateTime now = LocalDateTime.now();
        int expireMin = support.expireMinutes();
        LocalDateTime expireTime = now.plusMinutes(expireMin);

        // 1) 占位订单：抢注幂等 token（uk_order_idem）；calc_hash 为空表示处理中
        TradeOrder order = new TradeOrder();
        order.setTenantId(tenantId);
        order.setOrderNo(orderNo);
        order.setIdempotentToken(token);
        order.setRequestHash(reqHash);
        order.setCalcHash("");
        order.setStoreId(req.getStoreId());
        order.setBrandId(store.getBrandId() == null ? 0L : store.getBrandId());
        order.setMemberId(memberId);
        order.setOrderType(meta == null ? "NORMAL" : "DINE_IN");
        order.setActivityId(0L);
        order.setGroupId(0L);
        order.setTableId(meta == null ? 0L : meta.tableId);
        order.setTableNo(meta == null ? "" : TradeSupport.truncate(meta.tableNo, 32));
        order.setGuestCount(meta == null ? 0 : meta.guestCount);
        order.setRemark(meta == null ? "" : TradeSupport.truncate(meta.remark, 255));
        order.setStatus("CREATED");
        order.setTotalAmount(TradeSupport.scale2(null));
        order.setPromoAmount(TradeSupport.scale2(null));
        order.setCouponAmount(TradeSupport.scale2(null));
        order.setPointsAmount(TradeSupport.scale2(null));
        order.setPayableAmount(TradeSupport.scale2(null));
        order.setPaidAmount(TradeSupport.scale2(null));
        order.setRefundedAmount(TradeSupport.scale2(null));
        order.setCouponInstanceId(0L);
        order.setUsedPoints(0);
        order.setExpireTime(expireTime);
        order.setCloseReason("");
        order.setStockSettled(0);
        order.setMqPublished(0);
        order.setReleaseDone(0);
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            TradeOrder other = support.findByToken(tenantId, token);
            if (other != null) return replay(other, reqHash);
            throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "下单冲突，请重试");
        }

        boolean couponLocked = false;
        boolean pointsDeducted = false;
        boolean stockReserved = false;
        boolean finalized = false;
        int usedPointsDeducted = 0;
        Long couponId = req.getCouponInstanceId() != null && req.getCouponInstanceId() > 0 ? req.getCouponInstanceId() : 0L;
        List<TradeDtos.OrderItemReq> reservedItems = new ArrayList<>();
        try {
            // 2) 试算（带 calcHash 校验，价格/活动变化 → 40904）
            TradeDtos.CalculateReq creq = new TradeDtos.CalculateReq();
            creq.setStoreId(req.getStoreId());
            creq.setDineIn(meta != null);
            creq.setMemberId(memberId);
            creq.setItems(req.getItems());
            creq.setCouponInstanceId(req.getCouponInstanceId());
            creq.setUsePoints(req.getUsePoints());
            TradeCalcService.CalcOutcome calc = calcService.calc(tenantId, creq, req.getCalcHash());
            MarketingApiDtos.CalculateResp resp = calc.getResp();
            int usedPoints = resp.getUsedPoints() == null ? 0 : resp.getUsedPoints();

            // 3) 锁券
            if (couponId > 0 && resp.getCouponAmount() != null && resp.getCouponAmount().signum() > 0) {
                MarketingApiDtos.CouponOpReq op = new MarketingApiDtos.CouponOpReq();
                op.setTenantId(tenantId);
                op.setInstanceId(couponId);
                op.setOrderNo(orderNo);
                op.setMemberId(memberId);
                op.setTtlSeconds(expireMin * 60);
                try {
                    marketingFeignClient.lockCoupon(op);
                } catch (Exception e) {
                    throw FeignErrorUtil.toBiz(e);
                }
                couponLocked = true;
            }

            // 4) 扣积分
            if (usedPoints > 0) {
                if (memberId <= 0) throw new BizException(ErrorCode.POINTS_NOT_ENOUGH, "使用积分抵扣需指定会员");
                MemberApiDtos.PointsReq pr = new MemberApiDtos.PointsReq();
                pr.setTenantId(tenantId);
                pr.setMemberId(memberId);
                pr.setPoints(usedPoints);
                pr.setBizNo(orderNo);
                pr.setRemark("下单积分抵扣");
                try {
                    memberFeignClient.pointsDeduct(pr);
                } catch (Exception e) {
                    throw FeignErrorUtil.toBiz(e);
                }
                pointsDeducted = true;
                usedPointsDeducted = usedPoints;
            }

            // 5) 预扣库存（商品 + 赠品）
            List<ProductApiDtos.Item> sitems = new ArrayList<>();
            for (TradeDtos.OrderItemReq it : req.getItems()) {
                ProductApiDtos.Item selected = stockItem(it.getProductId(), it.getSkuId(), it.getQty());
                selected.setChoices(it.getChoices());
                sitems.add(selected);
            }
            if (resp.getGiftItems() != null) {
                for (MarketingApiDtos.GiftItem g : resp.getGiftItems()) {
                    sitems.add(stockItem(g.getProductId(), 0L, g.getQty() == null || g.getQty() < 1 ? 1 : g.getQty()));
                }
            }
            ProductApiDtos.StockOpReq sreq = new ProductApiDtos.StockOpReq();
            sreq.setTenantId(tenantId);
            sreq.setStoreId(req.getStoreId());
            sreq.setBizNo(orderNo);
            sreq.setItems(sitems);
            ProductApiDtos.StockOpResult sres;
            try {
                sres = productFeignClient.reserve(sreq);
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
            if (sres == null || !Boolean.TRUE.equals(sres.getSuccess())) {
                String detail = "";
                if (sres != null && sres.getFailed() != null && !sres.getFailed().isEmpty()) {
                    detail = "，商品 " + sres.getFailed().get(0).getId() + " " + sres.getFailed().get(0).getReason();
                }
                throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "库存不足" + detail);
            }
            stockReserved = true;
            for (ProductApiDtos.Item si : sitems) {
                TradeDtos.OrderItemReq r = new TradeDtos.OrderItemReq();
                r.setProductId(si.getProductId());
                r.setSkuId(si.getSkuId());
                r.setQty(si.getQty());
                reservedItems.add(r);
            }

            // 6) 落单（本地事务）
            LocalDateTime finNow = LocalDateTime.now();
            TradeOrder upd = new TradeOrder();
            upd.setId(order.getId());
            upd.setCalcHash(resp.getCalcHash());
            upd.setTotalAmount(TradeSupport.scale2(resp.getTotalAmount()));
            upd.setPromoAmount(TradeSupport.scale2(resp.getPromoAmount()));
            upd.setCouponAmount(TradeSupport.scale2(resp.getCouponAmount()));
            upd.setPointsAmount(TradeSupport.scale2(resp.getPointsAmount()));
            upd.setPayableAmount(TradeSupport.scale2(resp.getPayableAmount()));
            upd.setCouponInstanceId(couponId);
            upd.setUsedPoints(usedPoints);
            upd.setCalcStepsJson(JsonUtil.toJson(resp.getSteps() == null ? new ArrayList<>() : resp.getSteps()));
            upd.setUpdatedAt(finNow);
            order.setTotalAmount(TradeSupport.scale2(resp.getTotalAmount()));
            order.setPayableAmount(TradeSupport.scale2(resp.getPayableAmount()));
            List<TradeOrderItem> itemRows = buildItems(order, calc, finNow);
            List<TradeOrderPromo> promoRows = buildPromos(order, resp, finNow);
            if (meta != null && meta.posRevision != null) {
                txService.finalizeTab(order, meta.posRevision, upd, itemRows, promoRows);
            } else {
                txService.finalizeOrder(upd, itemRows, promoRows);
            }
            finalized = true;

            // 7) 建支付单（幂等；失败时订单已成立，客户端用同 token 重试会在 replay 中补建）
            TradeOrder saved = support.requireOrderByNo(tenantId, orderNo);
            support.ensurePayment(saved);
            return buildCreateVO(saved);
        } catch (Exception e) {
            if (!finalized) {
                compensate(order, req, reservedItems, couponId, memberId, usedPointsDeducted,
                        stockReserved, pointsDeducted, couponLocked);
            }
            if (e instanceof BizException) throw (BizException) e;
            log.error("下单失败 orderNo={}", orderNo, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "下单失败，请稍后重试");
        }
    }

    private TradeDtos.OrderCreateVO replay(TradeOrder order, String reqHash) {
        if (!reqHash.equals(order.getRequestHash())) {
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "幂等键已被其他请求使用");
        }
        if (order.getCalcHash() == null || order.getCalcHash().trim().isEmpty()) {
            if (order.getCreatedAt() != null && order.getCreatedAt().isBefore(LocalDateTime.now().minusSeconds(60))) {
                orderMapper.deleteById(order.getId());
                throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "上次请求处理超时，请重试");
            }
            throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "相同请求处理中，请稍后重试");
        }
        if (!"NORMAL".equals(order.getOrderType()) && !"DINE_IN".equals(order.getOrderType())) {
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "幂等键已被其他请求使用");
        }
        if ("CREATED".equals(order.getStatus())) support.ensurePayment(order);
        return buildCreateVO(order);
    }

    private void compensate(TradeOrder order, TradeDtos.OrderCreateReq req, List<TradeDtos.OrderItemReq> reservedItems,
                            Long couponId, long memberId, int usedPoints, boolean stockReserved,
                            boolean pointsDeducted, boolean couponLocked) {
        Long tenantId = order.getTenantId();
        if (stockReserved && !reservedItems.isEmpty()) {
            try {
                ProductApiDtos.StockOpReq sreq = new ProductApiDtos.StockOpReq();
                sreq.setTenantId(tenantId);
                sreq.setStoreId(req.getStoreId());
                sreq.setBizNo(order.getOrderNo());
                List<ProductApiDtos.Item> its = new ArrayList<>();
                for (TradeDtos.OrderItemReq it : reservedItems) {
                    its.add(stockItem(it.getProductId(), it.getSkuId(), it.getQty()));
                }
                sreq.setItems(its);
                productFeignClient.release(sreq);
            } catch (Exception ex) {
                log.warn("下单补偿-释放库存失败 orderNo={} err={}", order.getOrderNo(), ex.getMessage());
            }
        }
        if (pointsDeducted) {
            try {
                MemberApiDtos.PointsReq pr = new MemberApiDtos.PointsReq();
                pr.setTenantId(tenantId);
                pr.setMemberId(memberId);
                pr.setPoints(usedPoints);
                pr.setBizNo(order.getOrderNo());
                pr.setRemark("下单失败返还积分");
                memberFeignClient.pointsRelease(pr);
            } catch (Exception ex) {
                log.warn("下单补偿-返还积分失败 orderNo={} err={}", order.getOrderNo(), ex.getMessage());
            }
        }
        if (couponLocked && couponId > 0) {
            try {
                MarketingApiDtos.CouponOpReq op = new MarketingApiDtos.CouponOpReq();
                op.setTenantId(tenantId);
                op.setInstanceId(couponId);
                op.setOrderNo(order.getOrderNo());
                op.setMemberId(memberId);
                op.setTtlSeconds(support.expireMinutes() * 60);
                marketingFeignClient.releaseCoupon(op);
            } catch (Exception ex) {
                log.warn("下单补偿-释放券失败 orderNo={} err={}", order.getOrderNo(), ex.getMessage());
            }
        }
        try {
            orderMapper.deleteById(order.getId());
        } catch (Exception ex) {
            log.warn("删除占位订单失败 orderNo={} err={}", order.getOrderNo(), ex.getMessage());
        }
    }

    private String requestHash(TradeDtos.OrderCreateReq req, DineInMeta meta) {
        StringBuilder sb = new StringBuilder();
        sb.append("store=").append(req.getStoreId());
        sb.append(";member=").append(req.getMemberId() == null ? 0 : req.getMemberId());
        sb.append(";coupon=").append(req.getCouponInstanceId() == null ? 0 : req.getCouponInstanceId());
        sb.append(";points=").append(req.getUsePoints() == null ? 0 : req.getUsePoints());
        sb.append(";calcHash=").append(req.getCalcHash() == null ? "" : req.getCalcHash().trim());
        if (meta != null) {
            sb.append(";table=").append(meta.tableId);
            sb.append(";guest=").append(meta.guestCount);
            sb.append(";remark=").append(meta.remark);
        }
        List<String> its = new ArrayList<>();
        for (TradeDtos.OrderItemReq it : req.getItems()) {
            List<String> options = it.getChoices();
            String suffix = "";
            if (options != null && !options.isEmpty()) {
                List<String> sorted = new ArrayList<>(options);
                if (sorted.contains(null)) throw new BizException(ErrorCode.BAD_REQUEST, "选项不能为空");
                Collections.sort(sorted);
                for (String option : sorted) suffix += ":" + option.length() + ":" + option;
            }
            its.add(it.getProductId() + ":" + (it.getSkuId() == null ? 0 : it.getSkuId()) + ":" + it.getQty() + suffix);
        }
        Collections.sort(its);
        sb.append(";items=").append(String.join(",", its));
        return TradeSupport.sha256(sb.toString());
    }

    private static ProductApiDtos.Item stockItem(Long productId, Long skuId, Integer qty) {
        ProductApiDtos.Item pi = new ProductApiDtos.Item();
        pi.setProductId(productId);
        pi.setSkuId(skuId == null ? 0L : skuId);
        pi.setQty(qty);
        return pi;
    }

    private List<TradeOrderItem> buildItems(TradeOrder order, TradeCalcService.CalcOutcome calc, LocalDateTime now) {
        List<TradeOrderItem> rows = new ArrayList<>();
        List<ProductApiDtos.PriceItem> prices = calc.getPrices();
        for (ProductApiDtos.PriceItem p : prices) {
            TradeOrderItem it = new TradeOrderItem();
            it.setTenantId(order.getTenantId());
            it.setOrderId(order.getId());
            it.setProductId(p.getProductId());
            it.setSkuId(p.getSkuId() == null ? 0L : p.getSkuId());
            it.setProductName(TradeSupport.truncate(p.getProductName() == null ? ("商品#" + p.getProductId()) : p.getProductName(), 128));
            it.setSpec(TradeSupport.truncate(p.getSpec() == null ? "" : p.getSpec(), 255));
            BigDecimal unit = TradeSupport.scale2(p.getEffectivePrice());
            // 以门店生效价作为原价快照；活动/会员减免明细落 trade_order_promo 与 calc_steps_json
            it.setUnitPrice(unit);
            it.setCostPrice(p.getCostPrice());
            it.setPromoUnitPrice(unit);
            it.setFinalUnitPrice(unit);
            it.setQty(p.getQty());
            it.setAmount(TradeSupport.scale2(unit.multiply(BigDecimal.valueOf(p.getQty()))));
            it.setIsGift(0);
            it.setJoinMemberDiscount(Boolean.FALSE.equals(p.getJoinMemberDiscount()) ? 0 : 1);
            it.setCreatedAt(now);
            rows.add(it);
        }
        List<MarketingApiDtos.GiftItem> gifts = calc.getResp().getGiftItems();
        if (gifts != null && !gifts.isEmpty()) {
            List<ProductApiDtos.PriceItem> giftPrices = resolveGiftPrices(order.getTenantId(), order.getStoreId(), gifts);
            for (int i = 0; i < gifts.size(); i++) {
                MarketingApiDtos.GiftItem g = gifts.get(i);
                ProductApiDtos.PriceItem gp = giftPrices == null || i >= giftPrices.size() ? null : giftPrices.get(i);
                TradeOrderItem it = new TradeOrderItem();
                it.setTenantId(order.getTenantId());
                it.setOrderId(order.getId());
                it.setProductId(g.getProductId());
                it.setSkuId(0L);
                it.setProductName(TradeSupport.truncate(
                        gp != null && gp.getProductName() != null ? gp.getProductName() : ("赠品#" + g.getProductId()), 128));
                it.setSpec(TradeSupport.truncate(gp != null && gp.getSpec() != null ? gp.getSpec() : "", 64));
                BigDecimal up = gp != null && gp.getEffectivePrice() != null
                        ? TradeSupport.scale2(gp.getEffectivePrice()) : TradeSupport.scale2(null);
                it.setUnitPrice(up);
                it.setPromoUnitPrice(up);
                it.setFinalUnitPrice(up);
                it.setQty(g.getQty() == null || g.getQty() < 1 ? 1 : g.getQty());
                it.setAmount(TradeSupport.scale2(null));
                it.setIsGift(1);
                it.setJoinMemberDiscount(0);
                it.setCreatedAt(now);
                rows.add(it);
            }
        }
        return rows;
    }

    private List<ProductApiDtos.PriceItem> resolveGiftPrices(Long tenantId, Long storeId, List<MarketingApiDtos.GiftItem> gifts) {
        try {
            ProductApiDtos.PriceBatchReq preq = new ProductApiDtos.PriceBatchReq();
            preq.setTenantId(tenantId);
            preq.setStoreId(storeId);
            List<ProductApiDtos.Item> its = new ArrayList<>();
            for (MarketingApiDtos.GiftItem g : gifts) {
                its.add(stockItem(g.getProductId(), 0L, g.getQty() == null || g.getQty() < 1 ? 1 : g.getQty()));
            }
            preq.setItems(its);
            return productFeignClient.priceBatch(preq);
        } catch (Exception e) {
            log.warn("查询赠品信息失败: {}", e.getMessage());
            return null;
        }
    }

    private List<TradeOrderPromo> buildPromos(TradeOrder order, MarketingApiDtos.CalculateResp resp, LocalDateTime now) {
        List<TradeOrderPromo> rows = new ArrayList<>();
        if (resp.getSteps() == null) return rows;
        List<MarketingApiDtos.GiftItem> gifts = resp.getGiftItems() == null ? new ArrayList<>() : resp.getGiftItems();
        for (MarketingApiDtos.Step st : resp.getSteps()) {
            if (st == null || st.getHits() == null) continue;
            for (MarketingApiDtos.StepHit h : st.getHits()) {
                TradeOrderPromo p = new TradeOrderPromo();
                p.setTenantId(order.getTenantId());
                p.setOrderId(order.getId());
                p.setPromoStage(st.getStage());
                p.setPromoType(resolvePromoType(st.getStage(), h));
                p.setActivityId(h.getActivityId() == null ? 0L : h.getActivityId());
                p.setCouponInstanceId(h.getInstanceId() == null ? 0L : h.getInstanceId());
                p.setTitle(TradeSupport.truncate(h.getTitle() == null ? "" : h.getTitle(), 128));
                p.setDiscountAmount(TradeSupport.scale2(h.getDiscountAmount()));
                if (h.getActivityId() != null && h.getActivityId() > 0) {
                    List<MarketingApiDtos.GiftItem> actGifts = new ArrayList<>();
                    for (MarketingApiDtos.GiftItem g : gifts) {
                        if (h.getActivityId().equals(g.getActivityId())) actGifts.add(g);
                    }
                    if (!actGifts.isEmpty()) p.setGiftJson(TradeSupport.truncate(JsonUtil.toJson(actGifts), 1000));
                }
                p.setCreatedAt(now);
                rows.add(p);
            }
        }
        return rows;
    }

    private String resolvePromoType(String stage, MarketingApiDtos.StepHit h) {
        if (StringUtils.hasText(h.getType())) return TradeSupport.truncate(h.getType(), 32);
        if ("MEMBER".equals(stage)) return "MEMBER_DISCOUNT";
        if ("COUPON".equals(stage)) return "COUPON";
        if ("POINTS".equals(stage)) return "POINTS";
        return TradeSupport.truncate(StringUtils.hasText(h.getRule()) ? h.getRule() : stage, 32);
    }

    private TradeDtos.OrderCreateVO buildCreateVO(TradeOrder o) {
        TradeDtos.OrderCreateVO vo = new TradeDtos.OrderCreateVO();
        vo.setOrderNo(o.getOrderNo());
        vo.setStatus(o.getStatus());
        vo.setOrderType(o.getOrderType());
        vo.setTableId(o.getTableId());
        vo.setTableNo(o.getTableNo());
        vo.setGuestCount(o.getGuestCount());
        vo.setRemark(o.getRemark());
        vo.setTotalAmount(o.getTotalAmount());
        vo.setPromoAmount(o.getPromoAmount());
        vo.setCouponAmount(o.getCouponAmount());
        vo.setPointsAmount(o.getPointsAmount());
        vo.setPayableAmount(o.getPayableAmount());
        vo.setUsedPoints(o.getUsedPoints());
        vo.setExpireTime(o.getExpireTime());
        vo.setPayNo(support.payNoOf(o.getOrderNo()));
        vo.setPayStatus(support.payStatusOf(o));
        vo.setCalcHash(o.getCalcHash());
        vo.setSteps(support.parseSteps(o.getCalcStepsJson()));
        return vo;
    }

    // ===================== 查询 =====================

    public TradeDtos.OrderVO get(UserContext ctx, String orderNo) {
        TradeOrder o = support.requireOrderByNo(ctx.getTenantId(), orderNo);
        support.checkAccess(ctx, o);
        return toVO(o);
    }

    /** 按租户 + 订单号读取详情（C 端等调用方已自行完成归属校验）。 */
    public TradeDtos.OrderVO detail(Long tenantId, String orderNo) {
        return toVO(support.requireOrderByNo(tenantId, orderNo));
    }

    /** 内部只读摘要（AI 客服查订单工具）：按租户 + 订单号查询，不做数据范围校验（调用方为同租户内部服务）。 */
    public TradeApiDtos.OrderBrief internalBrief(Long tenantId, String orderNo) {
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        if (!StringUtils.hasText(orderNo)) throw new BizException(ErrorCode.BAD_REQUEST, "orderNo 必填");
        TradeOrder o = support.requireOrderByNo(tenantId, orderNo.trim());
        TradeApiDtos.OrderBrief b = new TradeApiDtos.OrderBrief();
        b.setOrderNo(o.getOrderNo());
        b.setOrderType(o.getOrderType());
        b.setStatus(o.getStatus());
        b.setStoreId(o.getStoreId());
        b.setMemberId(o.getMemberId());
        b.setTotalAmount(o.getTotalAmount());
        b.setPromoAmount(o.getPromoAmount());
        b.setCouponAmount(o.getCouponAmount());
        b.setPointsAmount(o.getPointsAmount());
        b.setPayableAmount(o.getPayableAmount());
        b.setPaidAmount(o.getPaidAmount());
        b.setCreatedAt(o.getCreatedAt());
        b.setPaidTime(o.getPaidTime());
        b.setClosedTime(o.getClosedTime());
        for (TradeOrderItem it : support.itemsOf(o.getId())) {
            TradeApiDtos.OrderItemBrief ib = new TradeApiDtos.OrderItemBrief();
            ib.setProductName(it.getProductName());
            ib.setSpec(it.getSpec());
            ib.setQty(it.getQty());
            ib.setFinalUnitPrice(it.getFinalUnitPrice());
            ib.setAmount(it.getAmount());
            b.getItems().add(ib);
        }
        return b;
    }

    public PageResult<TradeDtos.OrderSummaryVO> page(UserContext ctx, long pageNum, long pageSize, String status,
                                                     String orderType, Long memberId, Long storeId) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        long current = Math.max(pageNum, 1);
        LambdaQueryWrapper<TradeOrder> qw = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getTenantId, ctx.getTenantId());
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) {
            // 不限
        } else if ("BRAND".equals(scope)) {
            if (ctx.getBrandId() == null) return PageResult.of(0, new ArrayList<>());
            qw.eq(TradeOrder::getBrandId, ctx.getBrandId());
        } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) return PageResult.of(0, new ArrayList<>());
            qw.in(TradeOrder::getStoreId, ctx.getStoreIds());
        } else {
            if (ctx.getUserId() == null) return PageResult.of(0, new ArrayList<>());
            qw.eq(TradeOrder::getMemberId, ctx.getUserId());
        }
        if (memberId != null && ("ALL".equals(scope) || "BRAND".equals(scope) || "STORE".equals(scope) || "CUSTOM".equals(scope))) {
            qw.eq(TradeOrder::getMemberId, memberId);
        }
        if (storeId != null) qw.eq(TradeOrder::getStoreId, storeId);
        if (StringUtils.hasText(status)) qw.eq(TradeOrder::getStatus, status.trim());
        if (StringUtils.hasText(orderType)) qw.eq(TradeOrder::getOrderType, orderType.trim());
        qw.orderByDesc(TradeOrder::getId);
        Page<TradeOrder> page = orderMapper.selectPage(new Page<>(current, size), qw);
        List<TradeDtos.OrderSummaryVO> list = new ArrayList<>();
        for (TradeOrder o : page.getRecords()) {
            TradeDtos.OrderSummaryVO vo = new TradeDtos.OrderSummaryVO();
            vo.setOrderNo(o.getOrderNo());
            vo.setOrderType(o.getOrderType());
            vo.setActivityId(o.getActivityId());
            vo.setGroupId(o.getGroupId());
            vo.setTableId(o.getTableId());
            vo.setTableNo(o.getTableNo());
            vo.setGuestCount(o.getGuestCount());
            vo.setRemark(o.getRemark());
            vo.setStatus(o.getStatus());
            vo.setStoreId(o.getStoreId());
            vo.setMemberId(o.getMemberId());
            vo.setTotalAmount(o.getTotalAmount());
            vo.setPromoAmount(o.getPromoAmount());
            vo.setCouponAmount(o.getCouponAmount());
            vo.setPointsAmount(o.getPointsAmount());
            vo.setPayableAmount(o.getPayableAmount());
            vo.setPaidAmount(o.getPaidAmount());
            vo.setRefundedAmount(o.getRefundedAmount());
            vo.setExpireTime(o.getExpireTime());
            vo.setPaidTime(o.getPaidTime());
            vo.setClosedTime(o.getClosedTime());
            vo.setCreatedAt(o.getCreatedAt());
            list.add(vo);
        }
        return PageResult.of(page.getTotal(), list);
    }

    private TradeDtos.OrderVO toVO(TradeOrder o) {
        TradeDtos.OrderVO vo = new TradeDtos.OrderVO();
        vo.setId(o.getId());
        vo.setOrderNo(o.getOrderNo());
        vo.setStoreId(o.getStoreId());
        vo.setBrandId(o.getBrandId());
        vo.setMemberId(o.getMemberId());
        vo.setOrderType(o.getOrderType());
        vo.setActivityId(o.getActivityId());
        vo.setGroupId(o.getGroupId());
        vo.setTableId(o.getTableId());
        vo.setTableNo(o.getTableNo());
        vo.setGuestCount(o.getGuestCount());
        vo.setRemark(o.getRemark());
        vo.setStatus(o.getStatus());
        vo.setTotalAmount(o.getTotalAmount());
        vo.setPromoAmount(o.getPromoAmount());
        vo.setCouponAmount(o.getCouponAmount());
        vo.setPointsAmount(o.getPointsAmount());
        vo.setPayableAmount(o.getPayableAmount());
        vo.setPaidAmount(o.getPaidAmount());
        vo.setRefundedAmount(o.getRefundedAmount());
        vo.setCouponInstanceId(o.getCouponInstanceId());
        vo.setUsedPoints(o.getUsedPoints());
        vo.setExpireTime(o.getExpireTime());
        vo.setPaidTime(o.getPaidTime());
        vo.setClosedTime(o.getClosedTime());
        vo.setCloseReason(o.getCloseReason());
        vo.setReleaseDone(o.getReleaseDone());
        vo.setCreatedAt(o.getCreatedAt());
        for (TradeOrderItem it : support.itemsOf(o.getId())) {
            TradeDtos.OrderItemVO iv = new TradeDtos.OrderItemVO();
            iv.setId(it.getId());
            iv.setProductId(it.getProductId());
            iv.setSkuId(it.getSkuId());
            iv.setProductName(it.getProductName());
            iv.setSpec(it.getSpec());
            iv.setUnitPrice(it.getUnitPrice());
            iv.setPromoUnitPrice(it.getPromoUnitPrice());
            iv.setFinalUnitPrice(it.getFinalUnitPrice());
            iv.setQty(it.getQty());
            iv.setAmount(it.getAmount());
            iv.setIsGift(it.getIsGift());
            iv.setJoinMemberDiscount(it.getJoinMemberDiscount());
            vo.getItems().add(iv);
        }
        for (TradeOrderPromo p : support.promosOf(o.getId())) {
            TradeDtos.OrderPromoVO pv = new TradeDtos.OrderPromoVO();
            pv.setId(p.getId());
            pv.setPromoStage(p.getPromoStage());
            pv.setPromoType(p.getPromoType());
            pv.setActivityId(p.getActivityId());
            pv.setCouponInstanceId(p.getCouponInstanceId());
            pv.setTitle(p.getTitle());
            pv.setDiscountAmount(p.getDiscountAmount());
            pv.setGiftJson(p.getGiftJson());
            vo.getPromos().add(pv);
        }
        vo.setSteps(support.parseSteps(o.getCalcStepsJson()));
        TradeOrderReview review = reviewMapper.selectList(new LambdaQueryWrapper<TradeOrderReview>()
                        .eq(TradeOrderReview::getOrderId, o.getId()).last("LIMIT 1"))
                .stream().findFirst().orElse(null);
        if (review != null) vo.setReview(toReviewVO(review));
        return vo;
    }

    // ===================== 取消 / 退单释放 =====================

    public TradeDtos.OrderVO cancel(UserContext ctx, String orderNo, String reason) {
        TradeOrder o = support.requireOrderByNo(ctx.getTenantId(), orderNo);
        support.checkAccess(ctx, o);
        return doCancel(o, reason);
    }

    /** C 端取消本人会话下的待支付堂食订单（订单归属由调用方按 C 会话校验）。 */
    public TradeDtos.OrderVO cancelDineIn(Long tenantId, String orderNo, String reason) {
        TradeOrder o = support.requireOrderByNo(tenantId, orderNo);
        return doCancel(o, reason);
    }

    private TradeDtos.OrderVO doCancel(TradeOrder o, String reason) {
        if ("CLOSED".equals(o.getStatus())) {
            releaseOrder(o);
            return toVO(support.requireOrderByNo(o.getTenantId(), o.getOrderNo()));
        }
        if (!"CREATED".equals(o.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "仅待支付订单可取消，当前状态: " + o.getStatus());
        }
        String r = StringUtils.hasText(reason) ? TradeSupport.truncate(reason.trim(), 32) : "USER_CANCEL";
        int rows = orderMapper.closeIfCreated(o.getTenantId(), o.getOrderNo(), r, LocalDateTime.now());
        TradeOrder latest = support.requireOrderByNo(o.getTenantId(), o.getOrderNo());
        if (rows == 0 && !"CLOSED".equals(latest.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "订单状态已变化，无法取消");
        }
        releaseOrder(latest);
        return toVO(support.requireOrderByNo(o.getTenantId(), o.getOrderNo()));
    }

    /** 商户完成订单（PAID → COMPLETED，堂食出餐/结单）：按后台数据范围校验，幂等。 */
    public TradeDtos.OrderVO complete(UserContext ctx, String orderNo) {
        TradeOrder o = support.requireOrderByNo(ctx.getTenantId(), orderNo);
        support.checkAccess(ctx, o);
        if ("COMPLETED".equals(o.getStatus())) {
            return toVO(o);
        }
        if (!"PAID".equals(o.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "仅已支付订单可完成，当前状态: " + o.getStatus());
        }
        int rows = orderMapper.markCompleted(o.getTenantId(), o.getOrderNo(), LocalDateTime.now());
        TradeOrder latest = support.requireOrderByNo(o.getTenantId(), o.getOrderNo());
        if (rows == 0 && !"COMPLETED".equals(latest.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "订单状态已变化，无法完成");
        }
        return toVO(latest);
    }

    private static final int STOCK = 1, POINTS = 2, COUPON = 4, PAYMENT = 8;
    private static final int ALL_RELEASED = STOCK | POINTS | COUPON | PAYMENT;

    /** 仅重试未完成的步骤。远端按订单号幂等，本地按位合并并发进度。 */
    public void releaseOrder(TradeOrder o) {
        if (Integer.valueOf(1).equals(o.getReleaseDone())) return;
        boolean refunded = "REFUNDED".equals(o.getStatus());
        if (!refunded && !"CLOSED".equals(o.getStatus())) return;
        int done = o.getReleaseSteps() == null ? 0 : o.getReleaseSteps();
        if (refunded) done |= COUPON | PAYMENT;
        done = attempt(o, done, STOCK, () -> support.releaseStock(o));
        done = attempt(o, done, POINTS, () -> support.returnPoints(o, refunded));
        done = attempt(o, done, COUPON, () -> support.unlockCoupon(o));
        done = attempt(o, done, PAYMENT, () -> support.closeOrderPayment(o));
        orderMapper.recordRelease(o.getTenantId(), o.getOrderNo(), done, ALL_RELEASED);
    }

    private int attempt(TradeOrder order, int done, int step, java.util.function.BooleanSupplier operation) {
        if ((done & step) != 0) return done;
        try {
            if (operation.getAsBoolean()) return done | step;
            log.warn("资源释放未确认 orderNo={} step={}", order.getOrderNo(), step);
        } catch (Exception ex) {
            log.warn("资源释放待重试 orderNo={} step={} err={}", order.getOrderNo(), step, ex.getMessage());
        }
        return done;
    }

    @Scheduled(fixedDelayString = "${saas.trade.close-expired-interval-ms:60000}")
    public void closeExpiredJob() {
        if (!closeExpiredEnabled) return;
        Runnable task = this::closeExpiredOnce;
        if (distributedLock == null) {
            task.run();
            return;
        }
        if (!distributedLock.runWithLock("trade-order-close-expired", 120000L, task)) {
            log.debug("订单超时关单任务未获取到分布式锁，跳过本轮");
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.restaurant.saas.framework.redis.DistributedLock distributedLock;

    private void closeExpiredOnce() {
        try {
            LocalDateTime now = LocalDateTime.now();
            List<TradeOrder> expired = orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                    .eq(TradeOrder::getStatus, "CREATED")
                    .lt(TradeOrder::getExpireTime, now)
                    .ne(TradeOrder::getCalcHash, "")
                    .orderByAsc(TradeOrder::getId).last("LIMIT 100"));
            for (TradeOrder o : expired) {
                int rows = orderMapper.closeIfCreated(o.getTenantId(), o.getOrderNo(), "TIMEOUT", now);
                TradeOrder latest = support.requireOrderByNo(o.getTenantId(), o.getOrderNo());
                if ("CLOSED".equals(latest.getStatus())) {
                    log.info("订单超时关单 orderNo={} rows={}", o.getOrderNo(), rows);
                    releaseOrder(latest);
                }
            }
            List<TradeOrder> pending = orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                    .in(TradeOrder::getStatus, "CLOSED", "REFUNDED").eq(TradeOrder::getReleaseDone, 0)
                    .orderByAsc(TradeOrder::getUpdatedAt)
                    .ne(TradeOrder::getCalcHash, "")
                    .orderByAsc(TradeOrder::getId).last("LIMIT 100"));
            for (TradeOrder o : pending) {
                log.info("补偿关单资源释放 orderNo={}", o.getOrderNo());
                releaseOrder(o);
            }
        } catch (Exception e) {
            log.warn("订单超时关单任务异常: {}", e.getMessage());
        }
    }

    // ===================== 支付成功（内部接口，pay 回调驱动） =====================

    public TradeApiDtos.PaidResp orderPaid(String orderNo, TradeApiDtos.PaidReq req) {
        if (!StringUtils.hasText(orderNo)) throw new BizException(ErrorCode.BAD_REQUEST, "orderNo 必填");
        if (req == null || req.getTenantId() == null || !support.payNoOf(orderNo).equals(req.getPayNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "支付回调租户或支付单号不正确");
        }
        TradeOrder o = support.requireOrderByNo(req.getTenantId(), orderNo);
        BigDecimal amount = req.getAmount();
        if (amount == null || TradeSupport.scale2(amount).compareTo(TradeSupport.scale2(o.getPayableAmount())) != 0) {
            throw new BizException(ErrorCode.PAY_AMOUNT_MISMATCH, "支付金额与订单应付金额不一致");
        }
        TradeApiDtos.PaidResp resp = new TradeApiDtos.PaidResp();
        resp.setOrderNo(orderNo);
        LocalDateTime now = LocalDateTime.now();
        int rows = orderMapper.markPaid(o.getTenantId(), orderNo, TradeSupport.scale2(amount), now);
        TradeOrder latest = support.requireOrderByNo(o.getTenantId(), orderNo);
        resp.setStatus(latest.getStatus());
        if (rows == 0) {
            resp.setChanged(false);
            return resp;
        }
        resp.setChanged(true);
        afterPaid(latest);
        return resp;
    }

    /** 支付成功后置动作：核销券 → 库存结算 → 支付发奖（ORDER_REWARD 等）→ 未命中奖励时按规则补基础积分/成长。 */
    private void afterPaid(TradeOrder o) {
        Long tenantId = o.getTenantId();
        if (o.getCouponInstanceId() != null && o.getCouponInstanceId() > 0) {
            try {
                marketingFeignClient.useCoupon(support.couponOp(o, o.getCouponInstanceId()));
            } catch (Exception e) {
                log.warn("券核销失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
            }
        }
        try {
            if (!"SECKILL".equals(o.getOrderType()) && o.getStoreId() != null && o.getStoreId() > 0) {
                List<TradeOrderItem> items = support.itemsOf(o.getId());
                if (!items.isEmpty()) {
                    productFeignClient.settle(support.stockReq(tenantId, o.getStoreId(), o.getOrderNo(), items));
                }
            }
            orderMapper.markStockSettled(tenantId, o.getOrderNo());
        } catch (Exception e) {
            log.warn("库存结算失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
        }
        if (o.getMemberId() == null || o.getMemberId() <= 0) return;

        boolean orderRewardApplied = false;
        try {
            MarketingApiDtos.DispatchReq d = new MarketingApiDtos.DispatchReq();
            d.setTenantId(tenantId);
            d.setMemberId(o.getMemberId());
            d.setEventType("PAY_SUCCESS");
            d.setBizKey(o.getOrderNo());
            d.setStoreId(o.getStoreId());
            d.setBrandId(o.getBrandId());
            d.setOrderNo(o.getOrderNo());
            d.setAmount(TradeSupport.scale2(o.getPaidAmount()));
            MarketingApiDtos.DispatchResp dr = marketingFeignClient.dispatchRewards(d);
            orderRewardApplied = dr != null && Boolean.TRUE.equals(dr.getOrderRewardApplied());
        } catch (Exception e) {
            log.warn("支付成功发奖失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
        }
        if (!orderRewardApplied) {
            baseEarn(o);
        }
    }

    /** 降级兜底：未命中 ORDER_REWARD 活动时按会员规则 POINT.EARN_PER_YUAN / GROWTH.PER_YUAN 发基础积分与成长值。 */
    private void baseEarn(TradeOrder o) {
        try {
            MemberApiDtos.EffectiveRules rules = memberFeignClient.effectiveRules(o.getTenantId(), o.getStoreId());
            int earnPerYuan = ruleInt(rules, "POINT.EARN_PER_YUAN");
            int growthPerYuan = ruleInt(rules, "GROWTH.PER_YUAN");
            BigDecimal paid = TradeSupport.scale2(o.getPaidAmount());
            int points = paid.multiply(BigDecimal.valueOf(earnPerYuan)).setScale(0, RoundingMode.FLOOR).intValue();
            int growth = paid.multiply(BigDecimal.valueOf(growthPerYuan)).setScale(0, RoundingMode.FLOOR).intValue();
            if (points > 0) {
                MemberApiDtos.PointsReq pr = new MemberApiDtos.PointsReq();
                pr.setTenantId(o.getTenantId());
                pr.setMemberId(o.getMemberId());
                pr.setPoints(points);
                pr.setBizNo(o.getOrderNo() + "-EARN");
                pr.setRemark("支付基础积分");
                memberFeignClient.pointsAdd(pr);
            }
            if (growth > 0) {
                MemberApiDtos.GrowthReq gr = new MemberApiDtos.GrowthReq();
                gr.setTenantId(o.getTenantId());
                gr.setMemberId(o.getMemberId());
                gr.setGrowth(growth);
                gr.setBizNo(o.getOrderNo() + "-GROWTH");
                memberFeignClient.growthAdd(gr);
            }
        } catch (Exception e) {
            log.warn("基础积分/成长补发失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
        }
    }

    private int ruleInt(MemberApiDtos.EffectiveRules rules, String key) {
        if (rules == null || rules.getRules() == null || !rules.getRules().containsKey(key)) return 0;
        MemberApiDtos.RuleItem item = rules.getRules().get(key);
        if (item == null || item.getValue() == null) return 0;
        try {
            return new BigDecimal(item.getValue().trim()).intValue();
        } catch (Exception e) {
            return 0;
        }
    }

    // ===================== 退款（P1，模拟） / 评价（P1） =====================

    /** 退款（支持部分退款与多次退款）：累计退款不超过实付；全额退完（剩余可退为 0）置 REFUNDED 并释放库存/抵扣积分，部分退款保持原状态。 */
    public TradeDtos.RefundResultVO refund(UserContext ctx, String orderNo, TradeDtos.RefundReq req) {
        TradeOrder o = support.requireOrderByNo(ctx.getTenantId(), orderNo);
        support.checkAccess(ctx, o);
        return processRefund(refundLedger.begin(o, req));
    }

    private TradeDtos.RefundResultVO processRefund(TradeRefundRequest r) {
        if ("PENDING".equals(r.getState())) {
            PayApiDtos.RefundReq request = new PayApiDtos.RefundReq();
            request.setTenantId(r.getTenantId());
            request.setPayNo(support.payNoOf(r.getOrderNo()));
            request.setBizNo(r.getOrderNo());
            request.setRequestId(r.getRequestId());
            request.setAmount(r.getAmount());
            request.setReason(r.getReason());
            PayApiDtos.RefundVO result;
            try {
                result = payFeignClient.refund(request);
            } catch (Exception ex) {
                BizException failure = FeignErrorUtil.toBiz(ex);
                if (failure.getCode() == ErrorCode.BAD_REQUEST.getCode()
                        || failure.getCode() == ErrorCode.STATE_CHANGED.getCode()
                        || failure.getCode() == ErrorCode.NOT_FOUND.getCode()) {
                    refundLedger.resolve(r, null);
                }
                throw failure;
            }
            if (result == null || !"SUCCESS".equals(result.getStatus()) || !StringUtils.hasText(result.getRefundNo())
                    || result.getAmount() == null || r.getAmount().compareTo(result.getAmount()) != 0) {
                throw new BizException(ErrorCode.SERVICE_BUSY, "退款结果待确认，请使用原请求号重试");
            }
            r.setRefundNo(result.getRefundNo());
            if (refundLedger.resolve(r, r.getRefundNo())) {
                TradeOrder saved = support.requireOrderByNo(r.getTenantId(), r.getOrderNo());
                if (r.full()) releaseOrder(saved);
                reconcileRewards(saved, r);
            }
        }
        TradeDtos.RefundResultVO vo = new TradeDtos.RefundResultVO();
        vo.setOrderNo(r.getOrderNo());
        vo.setOrderStatus(r.finalStatus());
        vo.setRefundNo(r.getRefundNo());
        vo.setRefundStatus("SUCCESS");
        vo.setAmount(r.getAmount());
        vo.setReason(r.getReason());
        vo.setRefundedAmount(r.getCumulative());
        vo.setRemainingRefundable(r.getPaid().subtract(r.getCumulative()));
        vo.setFullRefund(r.full());
        return vo;
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void retryRefunds() {
        for (TradeRefundRequest r : refundMapper.retryable()) {
            try {
                if (refundMapper.claim(r.getId(), r.getState()) == 0) continue;
                if ("PENDING".equals(r.getState())) processRefund(r);
                else reconcileRewards(support.requireOrderByNo(r.getTenantId(), r.getOrderNo()), r);
            } catch (Exception ex) {
                log.warn("重试退款失败 orderNo={} err={}", r.getOrderNo(), ex.getMessage());
            }
        }
    }

    private void reconcileRewards(TradeOrder o, TradeRefundRequest refund) {
        boolean done = true;
        if (o.getMemberId() != null && o.getMemberId() > 0) {
            MarketingApiDtos.RevokeReq r = new MarketingApiDtos.RevokeReq();
            r.setTenantId(o.getTenantId());
            r.setMemberId(o.getMemberId());
            r.setOrderNo(o.getOrderNo());
            r.setRefundNo(refund.getRefundNo());
            r.setRefundAmount(refund.getAmount());
            r.setRefundedTotal(refund.getCumulative());
            r.setPaidAmount(refund.getPaid());
            r.setFullRefund(refund.full());
            try {
                memberFeignClient.revokeBaseRewards(r);
            } catch (Exception e) {
                done = false;
                log.warn("基础奖励待追回 orderNo={} err={}", o.getOrderNo(), e.getMessage());
            }
            try {
                if (marketingFeignClient.revokeRewards(r) == null) done = false;
            } catch (Exception e) {
                done = false;
                log.warn("活动奖励待追回 orderNo={} err={}", o.getOrderNo(), e.getMessage());
            }
        }
        refundMapper.recordRewards(refund.getId(), done ? "DONE" : "REWARDS");
    }

    public TradeDtos.ReviewVO review(UserContext ctx, String orderNo, TradeDtos.ReviewReq req) {
        if (req == null || req.getRating() == null || req.getRating() < 1 || req.getRating() > 5) {
            throw new BizException(ErrorCode.BAD_REQUEST, "rating 必填且为 1~5");
        }
        TradeOrder o = support.requireOrderByNo(ctx.getTenantId(), orderNo);
        support.checkAccess(ctx, o);
        if (!"PAID".equals(o.getStatus()) && !"COMPLETED".equals(o.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "仅已支付订单可评价，当前状态: " + o.getStatus());
        }
        String tags = req.getTags() == null ? "" : req.getTags().trim();
        String content = req.getContent() == null ? "" : req.getContent().trim();
        if (tags.length() > 128) throw new BizException(ErrorCode.BAD_REQUEST, "tags 长度不能超过 128");
        if (content.length() > 512) throw new BizException(ErrorCode.BAD_REQUEST, "content 长度不能超过 512");
        Integer exists = reviewMapper.selectCount(new LambdaQueryWrapper<TradeOrderReview>()
                .eq(TradeOrderReview::getOrderId, o.getId()));
        if (exists != null && exists > 0) throw new BizException(ErrorCode.STATE_CHANGED, "订单已评价");
        long memberId = o.getMemberId() != null && o.getMemberId() > 0 ? o.getMemberId()
                : (ctx.getUserId() == null ? 0L : ctx.getUserId());
        TradeOrderReview r = new TradeOrderReview();
        r.setTenantId(o.getTenantId());
        r.setOrderId(o.getId());
        r.setMemberId(memberId);
        r.setStoreId(o.getStoreId() == null ? 0L : o.getStoreId());
        r.setRating(req.getRating());
        r.setTags(tags);
        r.setContent(content);
        r.setStatus(1);
        r.setCreatedAt(LocalDateTime.now());
        try {
            reviewMapper.insert(r);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.STATE_CHANGED, "订单已评价");
        }
        return toReviewVO(r);
    }

    private TradeDtos.ReviewVO toReviewVO(TradeOrderReview r) {
        TradeDtos.ReviewVO vo = new TradeDtos.ReviewVO();
        vo.setId(r.getId());
        vo.setOrderId(r.getOrderId());
        vo.setMemberId(r.getMemberId());
        vo.setStoreId(r.getStoreId());
        vo.setRating(r.getRating());
        vo.setTags(r.getTags());
        vo.setContent(r.getContent());
        vo.setCreatedAt(r.getCreatedAt());
        return vo;
    }
}
