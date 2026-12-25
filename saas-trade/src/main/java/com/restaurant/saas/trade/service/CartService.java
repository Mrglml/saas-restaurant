package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeCartItem;
import com.restaurant.saas.trade.mapper.TradeCartItemMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 购物车：按租户 + 门店 + 会员维护；同商品同规格合并数量（1~99）；
 * 列表实时通过 saas-product 内部批量算价接口取生效价/名称/可售状态（失败时降级只返回条目，不阻断）。
 * 结算复用现有下单链路：前端取购物车 items → POST /api/trade/calculate → POST /api/trade/orders。
 */
@Service
public class CartService {

    private static final Logger log = LoggerFactory.getLogger(CartService.class);
    private static final int MAX_QTY = 99;

    private final TradeCartItemMapper cartMapper;
    private final ProductFeignClient productFeignClient;
    private final TradeSupport support;

    public CartService(TradeCartItemMapper cartMapper, ProductFeignClient productFeignClient, TradeSupport support) {
        this.cartMapper = cartMapper;
        this.productFeignClient = productFeignClient;
        this.support = support;
    }

    /** 购物车列表（含实时价格/名称/可售状态/小计）。 */
    public TradeDtos.CartVO list(UserContext ctx, Long storeId, Long memberId) {
        if (storeId == null) throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        support.assertStoreAccess(ctx, storeId);
        support.assertMemberAccess(ctx, memberId);
        long mid = resolveMember(ctx, memberId);
        List<TradeCartItem> rows = cartMapper.selectList(new LambdaQueryWrapper<TradeCartItem>()
                .eq(TradeCartItem::getTenantId, ctx.getTenantId())
                .eq(TradeCartItem::getStoreId, storeId)
                .eq(TradeCartItem::getMemberId, mid)
                .orderByDesc(TradeCartItem::getId));
        return buildVO(ctx.getTenantId(), storeId, mid, rows);
    }

    /** 加入购物车：已存在同商品同规格则累加数量（上限 99）。 */
    public TradeDtos.CartVO add(UserContext ctx, TradeDtos.CartAddReq req) {
        if (req == null || req.getStoreId() == null || req.getProductId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "storeId/productId 必填");
        }
        support.assertStoreAccess(ctx, req.getStoreId());
        support.assertMemberAccess(ctx, req.getMemberId());
        long qty = req.getQty() == null ? 1 : req.getQty();
        if (qty < 1 || qty > MAX_QTY) throw new BizException(ErrorCode.BAD_REQUEST, "qty 范围 1~99");
        long mid = resolveMember(ctx, req.getMemberId());
        long skuId = req.getSkuId() == null || req.getSkuId() < 0 ? 0L : req.getSkuId();
        // 加购前校验商品存在性、SKU 归属与门店适用性（固定错误码：商品不存在 40401、SKU 不存在或不属于该商品 40001、
        // 门店未铺货/不适用 40301）；已铺货但停售/下架/库存不足仍允许加购，由列表标记 saleable=false 展示
        assertProductApplicable(ctx, req.getStoreId(), req.getProductId(), skuId, (int) qty);
        TradeCartItem existing = findOne(ctx.getTenantId(), req.getStoreId(), mid, req.getProductId(), skuId);
        LocalDateTime now = LocalDateTime.now();
        if (existing != null) {
            existing.setQty((int) Math.min(MAX_QTY, (existing.getQty() == null ? 0 : existing.getQty()) + qty));
            existing.setUpdatedAt(now);
            cartMapper.updateById(existing);
        } else {
            TradeCartItem item = new TradeCartItem();
            item.setTenantId(ctx.getTenantId());
            item.setStoreId(req.getStoreId());
            item.setMemberId(mid);
            item.setProductId(req.getProductId());
            item.setSkuId(skuId);
            item.setQty((int) qty);
            item.setCreatedAt(now);
            item.setUpdatedAt(now);
            cartMapper.insert(item);
        }
        return list(ctx, req.getStoreId(), mid);
    }

    /** 修改数量：qty<=0 视为删除。 */
    public TradeDtos.CartVO updateQty(UserContext ctx, Long id, TradeDtos.CartQtyReq req) {
        TradeCartItem item = requireOwn(ctx, id);
        support.assertStoreAccess(ctx, item.getStoreId());
        int qty = req == null || req.getQty() == null ? 0 : req.getQty();
        if (qty <= 0) {
            cartMapper.deleteById(item.getId());
        } else {
            item.setQty(Math.min(MAX_QTY, qty));
            item.setUpdatedAt(LocalDateTime.now());
            cartMapper.updateById(item);
        }
        return list(ctx, item.getStoreId(), item.getMemberId());
    }

    public TradeDtos.CartVO remove(UserContext ctx, Long id) {
        TradeCartItem item = requireOwn(ctx, id);
        support.assertStoreAccess(ctx, item.getStoreId());
        cartMapper.deleteById(item.getId());
        return list(ctx, item.getStoreId(), item.getMemberId());
    }

    public TradeDtos.CartVO clear(UserContext ctx, Long storeId, Long memberId) {
        if (storeId == null) throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        support.assertStoreAccess(ctx, storeId);
        support.assertMemberAccess(ctx, memberId);
        long mid = resolveMember(ctx, memberId);
        cartMapper.delete(new LambdaQueryWrapper<TradeCartItem>()
                .eq(TradeCartItem::getTenantId, ctx.getTenantId())
                .eq(TradeCartItem::getStoreId, storeId)
                .eq(TradeCartItem::getMemberId, mid));
        return buildVO(ctx.getTenantId(), storeId, mid, Collections.emptyList());
    }

    // ===================== 内部工具 =====================

    private long resolveMember(UserContext ctx, Long memberId) {
        long mid = memberId != null && memberId > 0 ? memberId
                : (ctx.getUserId() == null ? 0L : ctx.getUserId());
        if (mid <= 0) throw new BizException(ErrorCode.UNAUTHORIZED, "需登录会员操作购物车");
        return mid;
    }

    /** 调用商品内部批量算价接口校验加购商品（失败按 FeignErrorUtil 归一抛出，不吞异常）。 */
    private void assertProductApplicable(UserContext ctx, Long storeId, Long productId, long skuId, int qty) {
        ProductApiDtos.PriceBatchReq preq = new ProductApiDtos.PriceBatchReq();
        preq.setTenantId(ctx.getTenantId());
        preq.setStoreId(storeId);
        ProductApiDtos.Item it = new ProductApiDtos.Item();
        it.setProductId(productId);
        it.setSkuId(skuId);
        it.setQty(qty);
        preq.setItems(Collections.singletonList(it));
        List<ProductApiDtos.PriceItem> result;
        try {
            result = productFeignClient.priceBatch(preq);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (result == null || result.isEmpty() || result.get(0) == null) {
            throw new BizException(ErrorCode.SERVICE_BUSY, "商品校验失败，请稍后重试");
        }
        String reason = result.get(0).getReason();
        if ("商品不存在".equals(reason)) {
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在: " + productId);
        }
        if ("规格不存在或已停售".equals(reason)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "SKU 不存在或不属于该商品: " + skuId);
        }
        if ("门店未铺货".equals(reason)) {
            throw new BizException(ErrorCode.FORBIDDEN, "商品未铺货或不适用于该门店: " + productId);
        }
        // 其余（商品已停售/门店已下架/库存不足）均为已铺货商品当前不可售：允许加购，列表按 saleable=false 展示
    }

    private TradeCartItem requireOwn(UserContext ctx, Long id) {
        if (id == null) throw new BizException(ErrorCode.BAD_REQUEST, "id 必填");
        TradeCartItem item = cartMapper.selectById(id);
        if (item == null || !ctx.getTenantId().equals(item.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "购物车条目不存在: " + id);
        }
        return item;
    }

    private TradeCartItem findOne(Long tenantId, Long storeId, Long memberId, Long productId, Long skuId) {
        List<TradeCartItem> rows = cartMapper.selectList(new LambdaQueryWrapper<TradeCartItem>()
                .eq(TradeCartItem::getTenantId, tenantId)
                .eq(TradeCartItem::getStoreId, storeId)
                .eq(TradeCartItem::getMemberId, memberId)
                .eq(TradeCartItem::getProductId, productId)
                .eq(TradeCartItem::getSkuId, skuId)
                .last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private TradeDtos.CartVO buildVO(Long tenantId, Long storeId, Long memberId, List<TradeCartItem> rows) {
        TradeDtos.CartVO vo = new TradeDtos.CartVO();
        vo.setStoreId(storeId);
        vo.setMemberId(memberId);
        Map<String, ProductApiDtos.PriceItem> priceMap = loadPrices(tenantId, storeId, rows);
        BigDecimal total = BigDecimal.ZERO;
        int totalQty = 0;
        boolean allSaleable = true;
        for (TradeCartItem r : rows) {
            TradeDtos.CartItemVO iv = new TradeDtos.CartItemVO();
            iv.setId(r.getId());
            iv.setStoreId(r.getStoreId());
            iv.setProductId(r.getProductId());
            iv.setSkuId(r.getSkuId());
            iv.setQty(r.getQty());
            ProductApiDtos.PriceItem p = priceMap.get(r.getProductId() + ":" + (r.getSkuId() == null ? 0 : r.getSkuId()));
            if (p == null) p = priceMap.get(r.getProductId() + ":0");
            if (p == null && r.getSkuId() != null && r.getSkuId() > 0) p = priceMap.get(r.getProductId() + ":any");
            if (p != null) {
                iv.setProductName(p.getProductName());
                iv.setSpec(p.getSpec());
                iv.setUnit(p.getUnit());
                iv.setPrice(p.getEffectivePrice());
                iv.setSaleable(p.getSaleable());
                if (p.getEffectivePrice() != null) {
                    BigDecimal amt = p.getEffectivePrice()
                            .multiply(BigDecimal.valueOf(r.getQty() == null ? 0 : r.getQty()))
                            .setScale(2, RoundingMode.HALF_UP);
                    iv.setAmount(amt);
                    total = total.add(amt);
                }
            } else {
                iv.setSaleable(false);
            }
            if (!Boolean.TRUE.equals(iv.getSaleable())) allSaleable = false;
            totalQty += r.getQty() == null ? 0 : r.getQty();
            vo.getItems().add(iv);
        }
        vo.setTotalQty(totalQty);
        vo.setTotalAmount(total.setScale(2, RoundingMode.HALF_UP));
        vo.setAllSaleable(allSaleable && !rows.isEmpty());
        return vo;
    }

    /** 批量算价（实时生效价/名称/规格/可售）；失败时返回空 Map 降级展示。 */
    private Map<String, ProductApiDtos.PriceItem> loadPrices(Long tenantId, Long storeId, List<TradeCartItem> rows) {
        Map<String, ProductApiDtos.PriceItem> map = new HashMap<>();
        if (rows == null || rows.isEmpty()) return map;
        try {
            ProductApiDtos.PriceBatchReq req = new ProductApiDtos.PriceBatchReq();
            req.setTenantId(tenantId);
            req.setStoreId(storeId);
            List<ProductApiDtos.Item> items = new ArrayList<>();
            List<Long> productIds = new ArrayList<>();
            boolean anySku = false;
            for (TradeCartItem r : rows) {
                ProductApiDtos.Item it = new ProductApiDtos.Item();
                it.setProductId(r.getProductId());
                it.setSkuId(r.getSkuId());
                it.setQty(r.getQty());
                items.add(it);
                if (!productIds.contains(r.getProductId())) productIds.add(r.getProductId());
                if (r.getSkuId() != null && r.getSkuId() > 0) anySku = true;
            }
            req.setItems(items);
            List<ProductApiDtos.PriceItem> list = productFeignClient.priceBatch(req);
            if (list != null) {
                for (ProductApiDtos.PriceItem p : list) {
                    if (p.getProductId() == null) continue;
                    long sku = p.getSkuId() == null ? 0L : p.getSkuId();
                    map.put(p.getProductId() + ":" + sku, p);
                }
                // 未带 SKU 的条目（skuId=0）用商品维度结果兜底
                for (Long pid : productIds) {
                    if (!map.containsKey(pid + ":0")) {
                        for (Map.Entry<String, ProductApiDtos.PriceItem> e : map.entrySet()) {
                            if (e.getKey().startsWith(pid + ":")) {
                                map.put(pid + ":0", e.getValue());
                                break;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[CART] 购物车批量算价失败，降级展示（无价格）storeId={} err={}", storeId, e.getMessage());
        }
        return map;
    }
}
