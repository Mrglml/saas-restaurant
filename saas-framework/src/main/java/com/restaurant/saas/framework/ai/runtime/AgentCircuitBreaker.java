package com.restaurant.saas.framework.ai.runtime;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/**
 * 轻量熔断器（滑动窗口）：
 * CLOSED --窗口内失败数达到阈值--> OPEN --经过 openMs--> HALF_OPEN（放行一次探测）
 * --探测成功--> CLOSED；--探测失败--> OPEN。
 * 熔断打开时调用方应快速失败并走业务降级（如内置规则规划），避免持续打满失败的下游模型服务。
 */
public class AgentCircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final int windowSize;
    private final int failureThreshold;
    private final long openMs;
    private final LongSupplier clock;
    private final Deque<Boolean> window = new ArrayDeque<>();
    private State state = State.CLOSED;
    private long openedAt;

    public AgentCircuitBreaker(int windowSize, int failureThreshold, long openMs, LongSupplier clock) {
        this.windowSize = Math.max(1, windowSize);
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openMs = Math.max(0L, openMs);
        this.clock = clock;
    }

    /** 是否放行本次模型调用：OPEN 且未到探测时间返回 false；到点后放行一次（HALF_OPEN）。 */
    public synchronized boolean allowRequest() {
        if (state == State.CLOSED) return true;
        if (state == State.OPEN) {
            if (clock.getAsLong() - openedAt >= openMs) {
                state = State.HALF_OPEN;
                return true;
            }
            return false;
        }
        // HALF_OPEN：已有探测在途，其余请求快速失败
        return false;
    }

    public synchronized void recordSuccess() {
        if (state == State.HALF_OPEN) {
            state = State.CLOSED;
            window.clear();
            return;
        }
        push(true);
    }

    public synchronized void recordFailure() {
        if (state == State.HALF_OPEN) {
            state = State.OPEN;
            openedAt = clock.getAsLong();
            return;
        }
        push(false);
    }

    private void push(boolean success) {
        window.addLast(success);
        while (window.size() > windowSize) window.removeFirst();
        if (!success) {
            int failures = 0;
            for (Boolean ok : window) {
                if (!ok) failures++;
            }
            if (failures >= failureThreshold) {
                state = State.OPEN;
                openedAt = clock.getAsLong();
            }
        }
    }

    public synchronized State getState() {
        return state;
    }
}
