package com.restaurant.saas.marketing.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** 营销本地缓存（Caffeine）：生效规则 / 门店有效活动。写后按租户失效；TODO(M3) 接 Redis + MQ CFG_CHANGED 广播。 */
@Component
public class MarketingCache {

    private final Cache<String, Object> cache = Caffeine.newBuilder()
            .expireAfterWrite(5, TimeUnit.MINUTES)
            .maximumSize(5000)
            .build();

    @SuppressWarnings("unchecked")
    public <T> T get(String key) {
        return (T) cache.getIfPresent(key);
    }

    public void put(String key, Object value) {
        if (value != null) cache.put(key, value);
    }

    /** 写后失效该租户下所有缓存（活动/规则）。 */
    public void evictTenant(Long tenantId) {
        if (tenantId == null) return;
        String prefix = tenantId + ":";
        cache.asMap().keySet().removeIf(k -> k.startsWith(prefix));
    }
}
