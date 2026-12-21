package com.restaurant.saas.framework.redis;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 本地内存分布式锁（单 JVM 内生效）：本地/测试及 Redis 不可用时降级使用。
 * 仅保证单实例内互斥；多实例请开启 saas.redis.enabled=true 使用 Redis 实现。
 */
public class LocalDistributedLock implements DistributedLock {

    private final ConcurrentHashMap<String, Entry> held = new ConcurrentHashMap<>();

    @Override
    public <T> T executeWithLock(String key, long ttlMillis, Supplier<T> action) {
        String token = UUID.randomUUID().toString();
        if (!acquire(key, token, ttlMillis)) return null;
        try {
            return action.get();
        } finally {
            release(key, token);
        }
    }

    private boolean acquire(String key, String token, long ttlMillis) {
        long now = System.currentTimeMillis();
        boolean[] ok = {false};
        held.compute(key, (k, cur) -> {
            if (cur == null || cur.expireAt <= now) {
                ok[0] = true;
                return new Entry(token, now + Math.max(ttlMillis, 1L));
            }
            return cur;
        });
        return ok[0];
    }

    private void release(String key, String token) {
        held.computeIfPresent(key, (k, cur) -> token.equals(cur.token) ? null : cur);
    }

    private static final class Entry {
        final String token;
        final long expireAt;

        Entry(String token, long expireAt) {
            this.token = token;
            this.expireAt = expireAt;
        }
    }
}
