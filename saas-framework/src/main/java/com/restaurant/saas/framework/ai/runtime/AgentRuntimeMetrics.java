package com.restaurant.saas.framework.ai.runtime;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Agent 运行时观测指标（无外部依赖，纯计数器，可接日志/Actuator 暴露）。 */
public class AgentRuntimeMetrics {

    private final AtomicLong startedRuns = new AtomicLong();
    private final AtomicLong successRuns = new AtomicLong();
    private final AtomicLong failedRuns = new AtomicLong();
    private final AtomicLong rejectedRuns = new AtomicLong();
    private final AtomicLong timeoutRuns = new AtomicLong();
    private final AtomicLong rateLimitedRuns = new AtomicLong();
    private final AtomicLong duplicateRuns = new AtomicLong();
    private final AtomicLong llmCalls = new AtomicLong();
    private final AtomicLong llmRetries = new AtomicLong();
    private final AtomicLong llmFailures = new AtomicLong();
    private final AtomicLong circuitOpenSkips = new AtomicLong();
    private final AtomicLong budgetExceeded = new AtomicLong();
    private final AtomicLong totalTokens = new AtomicLong();

    void runStarted() { startedRuns.incrementAndGet(); }
    void runSucceeded() { successRuns.incrementAndGet(); }
    void runFailed() { failedRuns.incrementAndGet(); }
    void runRejected() { rejectedRuns.incrementAndGet(); }
    void runTimeout() { timeoutRuns.incrementAndGet(); }
    void runRateLimited() { rateLimitedRuns.incrementAndGet(); }
    void runDuplicate() { duplicateRuns.incrementAndGet(); }
    void llmCall() { llmCalls.incrementAndGet(); }
    void llmRetry() { llmRetries.incrementAndGet(); }
    void llmFailure() { llmFailures.incrementAndGet(); }
    void circuitOpenSkip() { circuitOpenSkips.incrementAndGet(); }
    void budgetExceeded() { budgetExceeded.incrementAndGet(); }
    void addTokens(long tokens) { if (tokens > 0) totalTokens.addAndGet(tokens); }

    public long getStartedRuns() { return startedRuns.get(); }
    public long getSuccessRuns() { return successRuns.get(); }
    public long getFailedRuns() { return failedRuns.get(); }
    public long getRejectedRuns() { return rejectedRuns.get(); }
    public long getTimeoutRuns() { return timeoutRuns.get(); }
    public long getRateLimitedRuns() { return rateLimitedRuns.get(); }
    public long getDuplicateRuns() { return duplicateRuns.get(); }
    public long getLlmCalls() { return llmCalls.get(); }
    public long getLlmRetries() { return llmRetries.get(); }
    public long getLlmFailures() { return llmFailures.get(); }
    public long getCircuitOpenSkips() { return circuitOpenSkips.get(); }
    public long getBudgetExceeded() { return budgetExceeded.get(); }
    public long getTotalTokens() { return totalTokens.get(); }

    public Map<String, Long> snapshot() {
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("startedRuns", startedRuns.get());
        m.put("successRuns", successRuns.get());
        m.put("failedRuns", failedRuns.get());
        m.put("rejectedRuns", rejectedRuns.get());
        m.put("timeoutRuns", timeoutRuns.get());
        m.put("rateLimitedRuns", rateLimitedRuns.get());
        m.put("duplicateRuns", duplicateRuns.get());
        m.put("llmCalls", llmCalls.get());
        m.put("llmRetries", llmRetries.get());
        m.put("llmFailures", llmFailures.get());
        m.put("circuitOpenSkips", circuitOpenSkips.get());
        m.put("budgetExceeded", budgetExceeded.get());
        m.put("totalTokens", totalTokens.get());
        return m;
    }
}
