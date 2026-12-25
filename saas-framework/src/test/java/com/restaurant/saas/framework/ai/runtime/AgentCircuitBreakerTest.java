package com.restaurant.saas.framework.ai.runtime;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 熔断器单元测试：达阈值打开、openMs 后半开探测、探测成功关闭 / 失败重开。 */
class AgentCircuitBreakerTest {

    @Test
    void opensAfterThresholdAndRecoversAfterProbeSuccess() {
        long[] now = {1000L};
        AgentCircuitBreaker cb = new AgentCircuitBreaker(3, 2, 5000L, () -> now[0]);

        assertThat(cb.allowRequest()).isTrue();
        cb.recordFailure();
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.CLOSED);

        cb.recordFailure();
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.OPEN);
        assertThat(cb.allowRequest()).isFalse();

        now[0] += 4000; // 未到 openMs 仍拒绝
        assertThat(cb.allowRequest()).isFalse();

        now[0] += 1000; // 达到 openMs → 放行一次探测
        assertThat(cb.allowRequest()).isTrue();
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.HALF_OPEN);
        assertThat(cb.allowRequest()).isFalse(); // 探测在途时其余请求快速失败

        cb.recordSuccess(); // 探测成功 → 关闭
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.CLOSED);
        assertThat(cb.allowRequest()).isTrue();
    }

    @Test
    void reopensWhenProbeFails() {
        long[] now = {0L};
        AgentCircuitBreaker cb = new AgentCircuitBreaker(2, 1, 1000L, () -> now[0]);

        cb.recordFailure();
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.OPEN);

        now[0] = 1000L;
        assertThat(cb.allowRequest()).isTrue();
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.HALF_OPEN);

        cb.recordFailure();
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.OPEN);
        assertThat(cb.allowRequest()).isFalse();

        now[0] = 1500L;
        assertThat(cb.allowRequest()).isFalse();
        now[0] = 2000L; // 从重新打开时刻再等一个 openMs
        assertThat(cb.allowRequest()).isTrue();
    }

    @Test
    void successesKeepBreakerClosedWithinWindow() {
        long[] now = {0L};
        AgentCircuitBreaker cb = new AgentCircuitBreaker(3, 2, 1000L, () -> now[0]);
        cb.recordFailure();
        cb.recordSuccess();
        cb.recordFailure();
        // 窗口 [false, true, false] 失败 2 次 ≥ 阈值 2 → OPEN
        assertThat(cb.getState()).isEqualTo(AgentCircuitBreaker.State.OPEN);
    }
}
