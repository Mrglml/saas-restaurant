package com.restaurant.saas.framework.ai.runtime;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 按租户的固定窗口限流（默认 1 分钟窗口）：限制单个租户的 Agent 运行频率，
 * 防止单个商家刷爆模型调用、把成本转嫁给平台。
 */
public class TenantRateLimiter {

    private static final long WINDOW_MS = 60_000L;
    private static final int MAX_KEYS = 10_000;

    private final int limitPerWindow;
    private final LongSupplier clock;
    private final ConcurrentHashMap<Long, Window> windows = new ConcurrentHashMap<>();

    public TenantRateLimiter(int limitPerWindow, LongSupplier clock) {
        this.limitPerWindow = Math.max(1, limitPerWindow);
        this.clock = clock;
    }

    public boolean tryAcquire(Long tenantId) {
        if (tenantId == null) return false;
        long now = clock.getAsLong();
        if (windows.size() > MAX_KEYS) cleanup(now);
        Window w = windows.get(tenantId);
        if (w == null) {
            Window created = new Window(now);
            Window existing = windows.putIfAbsent(tenantId, created);
            w = existing == null ? created : existing;
        }
        synchronized (w) {
            if (now - w.windowStart >= WINDOW_MS) {
                w.windowStart = now;
                w.count = 0;
            }
            if (w.count >= limitPerWindow) return false;
            w.count++;
            return true;
        }
    }

    private void cleanup(long now) {
        Iterator<Map.Entry<Long, Window>> it = windows.entrySet().iterator();
        while (it.hasNext()) {
            Window w = it.next().getValue();
            synchronized (w) {
                if (now - w.windowStart >= 2 * WINDOW_MS) it.remove();
            }
        }
    }

    private static final class Window {
        long windowStart;
        int count;

        Window(long windowStart) {
            this.windowStart = windowStart;
        }
    }
}
