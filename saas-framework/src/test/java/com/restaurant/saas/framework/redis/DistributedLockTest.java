package com.restaurant.saas.framework.redis;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 分布式锁单元测试：本地锁互斥/异常释放/过期；Redis 锁获取释放/未获取跳过/Redis 故障降级本地。 */
class DistributedLockTest {

    @Test
    void localLockIsMutuallyExclusiveAndReleasesAfterRun() {
        LocalDistributedLock lock = new LocalDistributedLock();
        AtomicInteger runs = new AtomicInteger();
        Boolean outer = lock.executeWithLock("k1", 5000, () -> {
            runs.incrementAndGet();
            // 持锁期间重入/并发获取应失败
            assertThat(lock.executeWithLock("k1", 5000, () -> "inner")).isNull();
            return true;
        });
        assertThat(outer).isTrue();
        assertThat(runs.get()).isEqualTo(1);
        // 释放后可再次获取
        assertThat(lock.runWithLock("k1", 5000, () -> runs.incrementAndGet())).isTrue();
        assertThat(runs.get()).isEqualTo(2);
    }

    @Test
    void localLockReleasesWhenActionThrows() {
        LocalDistributedLock lock = new LocalDistributedLock();
        assertThatThrownBy(() -> lock.executeWithLock("k2", 5000, () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class).hasMessage("boom");
        assertThat(lock.runWithLock("k2", 5000, () -> { })).isTrue();
    }

    @Test
    void localLockExpiresAfterTtl() throws Exception {
        LocalDistributedLock lock = new LocalDistributedLock();
        Boolean reacquiredDuring = lock.executeWithLock("k3", 40, () -> {
            try {
                Thread.sleep(90);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            // 子任务 TTL 已过期，应可被重新获取
            return lock.executeWithLock("k3", 1000, () -> "reacquired") != null;
        });
        assertThat(reacquiredDuring).isTrue();
    }

    @SuppressWarnings("unchecked")
    private static ValueOperations<String, String> opsOf(StringRedisTemplate template) {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        return ops;
    }

    @Test
    void redisLockSetsKeyWithTtlAndReleasesWithLua() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.setIfAbsent(eq("saas:lock:job-a"), anyString(), eq(Duration.ofMillis(5000)))).thenReturn(true);

        RedisDistributedLock lock = new RedisDistributedLock(template);
        String result = lock.executeWithLock("job-a", 5000, () -> "done");

        assertThat(result).isEqualTo("done");
        verify(ops, times(1)).setIfAbsent(eq("saas:lock:job-a"), anyString(), eq(Duration.ofMillis(5000)));
        verify(template, times(1)).execute(any(RedisScript.class), eq(Collections.singletonList("saas:lock:job-a")), any());
    }

    @Test
    void redisLockSkipsWhenAlreadyHeld() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.setIfAbsent(eq("saas:lock:job-b"), anyString(), any(Duration.class))).thenReturn(false);

        RedisDistributedLock lock = new RedisDistributedLock(template);
        AtomicInteger runs = new AtomicInteger();
        assertThat(lock.executeWithLock("job-b", 5000, () -> {
            runs.incrementAndGet();
            return "x";
        })).isNull();
        assertThat(lock.runWithLock("job-b", 5000, runs::incrementAndGet)).isFalse();
        assertThat(runs.get()).isZero();
        verify(template, never()).execute(any(RedisScript.class), any(), any());
    }

    @Test
    void redisLockFallsBackToLocalWhenRedisThrows() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(new RuntimeException("redis down"));

        RedisDistributedLock lock = new RedisDistributedLock(template);
        assertThat(lock.executeWithLock("job-c", 5000, () -> "fallback-ok")).isEqualTo("fallback-ok");
        // 降级后本地互斥同样生效
        Boolean nested = lock.executeWithLock("job-c", 5000, () -> lock.runWithLock("job-c", 5000, () -> { }));
        assertThat(nested).isFalse();
    }

    @Test
    void redisLockSwallowsReleaseFailure() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(template.execute(any(RedisScript.class), any(), any())).thenThrow(new RuntimeException("release failed"));

        RedisDistributedLock lock = new RedisDistributedLock(template);
        assertThat(lock.executeWithLock("job-d", 5000, () -> "ok")).isEqualTo("ok");
    }
}
