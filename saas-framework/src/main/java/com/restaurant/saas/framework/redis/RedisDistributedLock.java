package com.restaurant.saas.framework.redis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Redis 分布式锁：SET key token NX PX ttl 获取，Lua 校验 token 后释放（避免误删他人锁）。
 * Redis 不可用时自动降级为本地锁并告警，保证单实例仍可执行（不阻断业务）。
 */
public class RedisDistributedLock implements DistributedLock {

    private static final Logger log = LoggerFactory.getLogger(RedisDistributedLock.class);
    private static final String PREFIX = "saas:lock:";
    private static final DefaultRedisScript<Long> UNLOCK = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate template;
    private final LocalDistributedLock fallback = new LocalDistributedLock();

    public RedisDistributedLock(StringRedisTemplate template) {
        this.template = template;
    }

    @Override
    public <T> T executeWithLock(String key, long ttlMillis, Supplier<T> action) {
        String redisKey = PREFIX + key;
        String token = UUID.randomUUID().toString();
        boolean acquired;
        try {
            acquired = Boolean.TRUE.equals(template.opsForValue()
                    .setIfAbsent(redisKey, token, Duration.ofMillis(Math.max(ttlMillis, 1000L))));
        } catch (Exception e) {
            log.warn("[REDIS] 分布式锁 Redis 不可用，降级本地锁 key={} err={}", key, e.getMessage());
            return fallback.executeWithLock(key, ttlMillis, action);
        }
        if (!acquired) return null;
        try {
            return action.get();
        } finally {
            try {
                template.execute(UNLOCK, Collections.singletonList(redisKey), token);
            } catch (Exception e) {
                log.warn("[REDIS] 释放分布式锁失败 key={} err={}", redisKey, e.getMessage());
            }
        }
    }
}
