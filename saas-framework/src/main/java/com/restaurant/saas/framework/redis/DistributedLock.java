package com.restaurant.saas.framework.redis;

import java.util.function.Supplier;

/**
 * 轻量分布式锁：单机/测试默认本地实现（{@link LocalDistributedLock}），
 * 开启 Redis 后自动切换为 Redis SET NX PX + Lua 校验释放（{@link RedisDistributedLock}）。
 */
public interface DistributedLock {

    /**
     * 尝试获取锁并执行 action；未拿到锁直接返回 null（调用方视为本轮已由其他实例执行而跳过）。
     * action 内部异常原样抛出，锁一定释放。
     */
    <T> T executeWithLock(String key, long ttlMillis, Supplier<T> action);

    /** 尝试获取锁并执行；返回是否实际执行（未拿到锁返回 false）。 */
    default boolean runWithLock(String key, long ttlMillis, Runnable action) {
        Boolean executed = executeWithLock(key, ttlMillis, () -> {
            action.run();
            return Boolean.TRUE;
        });
        return Boolean.TRUE.equals(executed);
    }
}
