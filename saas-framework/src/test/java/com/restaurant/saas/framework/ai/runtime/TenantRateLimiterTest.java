package com.restaurant.saas.framework.ai.runtime;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 租户限流单元测试：窗口内限额、跨租户隔离、下一分钟重置。 */
class TenantRateLimiterTest {

    @Test
    void limitsPerTenantAndResetsNextWindow() {
        long[] now = {0L};
        TenantRateLimiter limiter = new TenantRateLimiter(2, () -> now[0]);

        assertThat(limiter.tryAcquire(1L)).isTrue();
        assertThat(limiter.tryAcquire(1L)).isTrue();
        assertThat(limiter.tryAcquire(1L)).isFalse();

        // 其他租户互不影响
        assertThat(limiter.tryAcquire(2L)).isTrue();

        // 跨窗口（60s）后重置
        now[0] = 60_000L;
        assertThat(limiter.tryAcquire(1L)).isTrue();
        assertThat(limiter.tryAcquire(1L)).isTrue();
        assertThat(limiter.tryAcquire(1L)).isFalse();
    }

    @Test
    void nullTenantIsRejected() {
        TenantRateLimiter limiter = new TenantRateLimiter(5, () -> 0L);
        assertThat(limiter.tryAcquire(null)).isFalse();
    }
}
