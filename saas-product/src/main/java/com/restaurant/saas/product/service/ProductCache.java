package com.restaurant.saas.product.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.restaurant.saas.product.dto.ProductDtos;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 门店商品列表本地缓存（对应 {t:tid}:plist:{storeId}）。
 * TODO(M2)：切 Redis + CFG_CHANGED(type=PRODUCT) 广播失效。
 */
@Component
public class ProductCache {

    private final Cache<String, List<ProductDtos.StoreProductVO>> storeProducts = Caffeine.newBuilder()
            .maximumSize(2_000)
            .expireAfterWrite(5, TimeUnit.MINUTES)
            .build();

    public List<ProductDtos.StoreProductVO> get(Long tenantId, Long storeId) {
        return storeProducts.getIfPresent(key(tenantId, storeId));
    }

    public void put(Long tenantId, Long storeId, List<ProductDtos.StoreProductVO> list) {
        storeProducts.put(key(tenantId, storeId), list);
    }

    public void evictStore(Long tenantId, Long storeId) {
        storeProducts.invalidate(key(tenantId, storeId));
    }

    /** 连锁商品改动影响租户下所有门店铺货视图，保守清全租户。 */
    public void evictTenant(Long tenantId) {
        String prefix = tenantId + ":";
        storeProducts.asMap().keySet().removeIf(k -> k.startsWith(prefix));
    }

    private String key(Long tenantId, Long storeId) {
        return tenantId + ":" + storeId;
    }
}
