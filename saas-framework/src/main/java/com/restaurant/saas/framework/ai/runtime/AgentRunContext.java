package com.restaurant.saas.framework.ai.runtime;

import java.util.UUID;

/**
 * 单次 Agent 运行上下文：运行 ID、租户、截止时间、Token 预算、轮数计数。
 * 随一次 {@link AgentRuntime#execute} 创建，贯穿本次多轮 Function Calling 循环。
 */
public class AgentRunContext {

    private final String runId;
    private final Long tenantId;
    private final long startedAt;
    private final long deadlineAt;
    private final int maxTokens;
    private final int maxRounds;
    private int tokensUsed;
    private int roundsUsed;

    public AgentRunContext(Long tenantId, long deadlineAt, int maxTokens, int maxRounds) {
        this.runId = UUID.randomUUID().toString().replace("-", "");
        this.tenantId = tenantId;
        this.startedAt = System.currentTimeMillis();
        this.deadlineAt = deadlineAt;
        this.maxTokens = Math.max(1, maxTokens);
        this.maxRounds = Math.max(1, maxRounds);
    }

    public String getRunId() { return runId; }
    public Long getTenantId() { return tenantId; }
    public long getStartedAt() { return startedAt; }
    public long getDeadlineAt() { return deadlineAt; }

    public boolean isExpired() {
        return System.currentTimeMillis() > deadlineAt;
    }

    public long remainingMillis() {
        return Math.max(0L, deadlineAt - System.currentTimeMillis());
    }

    public int getMaxTokens() { return maxTokens; }
    public int getTokensUsed() { return tokensUsed; }
    public boolean budgetExceeded() { return tokensUsed >= maxTokens; }

    public void addTokens(int tokens) {
        if (tokens > 0) this.tokensUsed += tokens;
    }

    public int getMaxRounds() { return maxRounds; }
    public int getRoundsUsed() { return roundsUsed; }

    /** 进入下一轮；超过最大轮数返回 false，由编排循环据此停止。 */
    public boolean nextRound() {
        if (roundsUsed >= maxRounds) return false;
        roundsUsed++;
        return true;
    }
}
