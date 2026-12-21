package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.restaurant.saas.marketing.entity.MktActivity;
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
 * 营销缓存（门店有效活动）：两级缓存。
 * <ul>
 *   <li>L1 本地 Caffeine（5 分钟，单实例零依赖/Redis 不可用时仍可工作）；</li>
 *   <li>L2 Redis（saas.redis.enabled=true 时启用，key 前缀 saas:cache:mkt:，多实例共享，写后按租户删除）。</li>
 * </ul>
 */
@Component
public class MarketingCache {

    private static final Logger log = LoggerFactory.getLogger(MarketingCache.class);
    private static final String PREFIX = "saas:cache:mkt:";
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final Cache<String, Object> cache = Caffeine.newBuilder()
            .expireAfterWrite(5, TimeUnit.MINUTES)
            .maximumSize(5000)
            .build();

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Value("${saas.redis.enabled:false}")
    private boolean redisEnabled;

    /** 读取门店有效活动列表（先本地，再 Redis，均未命中返回 null）。 */
    @SuppressWarnings("unchecked")
    public List<MktActivity> getActivities(String key) {
        Object local = cache.getIfPresent(key);
        if (local != null) return (List<MktActivity>) local;
        if (redisEnabled && redisTemplate != null) {
            try {
                String json = redisTemplate.opsForValue().get(PREFIX + key);
                if (json != null) {
                    List<MktActivity> list = MAPPER.readValue(json, new TypeReference<List<MktActivity>>() {});
                    if (list != null) {
                        cache.put(key, list);
                        return list;
                    }
                }
            } catch (Exception e) {
                log.warn("[CACHE] 读取 Redis 活动缓存失败，回源数据库 key={} err={}", key, e.getMessage());
            }
        }
        return null;
    }

    public void putActivities(String key, List<MktActivity> list) {
        if (list == null) return;
        cache.put(key, list);
        if (redisEnabled && redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(PREFIX + key, MAPPER.writeValueAsString(list), TTL);
            } catch (Exception e) {
                log.warn("[CACHE] 写入 Redis 活动缓存失败 key={} err={}", key, e.getMessage());
            }
        }
    }

    /** 写后失效该租户下所有缓存（本地 + Redis）。 */
    public void evictTenant(Long tenantId) {
        if (tenantId == null) return;
        String prefix = tenantId + ":";
        cache.asMap().keySet().removeIf(k -> k.startsWith(prefix));
        if (redisEnabled && redisTemplate != null) {
            try {
                Set<String> keys = redisTemplate.keys(PREFIX + prefix + "*");
                if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);
            } catch (Exception e) {
                log.warn("[CACHE] 清理 Redis 活动缓存失败 tenantId={} err={}", tenantId, e.getMessage());
            }
        }
    }
}
