package com.restaurant.saas.product.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.restaurant.saas.product.dto.ProductDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 门店商品列表缓存：L1 本地 Caffeine + L2 Redis（saas.redis.enabled=true）。
 * Redis key：saas:cache:prod:v3:plist:{tenantId}:{storeId}，写后按门店/租户失效。
 */
@Component
public class ProductCache {

    private static final Logger log = LoggerFactory.getLogger(ProductCache.class);
    private static final String PREFIX = "saas:cache:prod:v3:plist:";
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final Cache<String, List<ProductDtos.StoreProductVO>> storeProducts = Caffeine.newBuilder()
            .maximumSize(2_000)
            .expireAfterWrite(5, TimeUnit.MINUTES)
            .build();

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Value("${saas.redis.enabled:false}")
    private boolean redisEnabled;

    public List<ProductDtos.StoreProductVO> get(Long tenantId, Long storeId) {
        String key = key(tenantId, storeId);
        List<ProductDtos.StoreProductVO> local = storeProducts.getIfPresent(key);
        if (local != null) return local;
        if (redisEnabled && redisTemplate != null) {
            try {
                String json = redisTemplate.opsForValue().get(PREFIX + key);
                if (json != null) {
                    List<ProductDtos.StoreProductVO> list = MAPPER.readValue(json,
                            new TypeReference<List<ProductDtos.StoreProductVO>>() {});
                    if (list != null) {
                        storeProducts.put(key, list);
                        return list;
                    }
                }
            } catch (Exception e) {
                log.warn("[CACHE] 读取 Redis 门店商品缓存失败 key={} err={}", key, e.getMessage());
            }
        }
        return null;
    }

    public void put(Long tenantId, Long storeId, List<ProductDtos.StoreProductVO> list) {
        if (list == null) return;
        String key = key(tenantId, storeId);
        storeProducts.put(key, list);
        if (redisEnabled && redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(PREFIX + key, MAPPER.writeValueAsString(list), TTL);
            } catch (Exception e) {
                log.warn("[CACHE] 写入 Redis 门店商品缓存失败 key={} err={}", key, e.getMessage());
            }
        }
    }

    public void evictStore(Long tenantId, Long storeId) {
        String key = key(tenantId, storeId);
        storeProducts.invalidate(key);
        if (redisEnabled && redisTemplate != null) {
            try {
                redisTemplate.delete(PREFIX + key);
            } catch (Exception e) {
                log.warn("[CACHE] 清理 Redis 门店商品缓存失败 key={} err={}", key, e.getMessage());
            }
        }
    }

    /** 连锁商品改动影响租户下所有门店铺货视图，保守清全租户（本地 + Redis）。 */
    public void evictTenant(Long tenantId) {
        String prefix = tenantId + ":";
        storeProducts.asMap().keySet().removeIf(k -> k.startsWith(prefix));
        if (redisEnabled && redisTemplate != null) {
            try {
                Set<String> keys = redisTemplate.keys(PREFIX + tenantId + ":*");
                if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);
            } catch (Exception e) {
                log.warn("[CACHE] 清理 Redis 租户商品缓存失败 tenantId={} err={}", tenantId, e.getMessage());
            }
        }
    }

    private String key(Long tenantId, Long storeId) {
        return tenantId + ":" + storeId;
    }
}
