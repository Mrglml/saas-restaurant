package com.restaurant.saas.framework.ai.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 生产级 Agent 运行时配置（saas.ai.runtime.*）。
 * 默认开启：为现有 Function Calling Agent 提供线程池隔离、限流、重试、熔断、Token 预算与观测。
 * 设为 saas.ai.runtime.enabled=false 可整体回滚为原同步直连调用。
 */
@ConfigurationProperties(prefix = "saas.ai.runtime")
public class AgentRuntimeProperties {

    /** 运行时总开关；关闭时 execute 同线程直通执行（用于回滚）。 */
    private boolean enabled = true;

    /** 隔离线程池最大并发数（线程池隔离：不与 Web 请求线程共享）。 */
    private int maxConcurrentRuns = 8;

    /** 隔离线程池排队上限，超出直接快速失败（SERVICE_BUSY）。 */
    private int queueCapacity = 32;

    /** 单次 Agent run 的总超时（毫秒），覆盖多轮模型调用与工具调用。 */
    private int runTimeoutMs = 30000;

    /** 单次 Agent run 的 Token 预算，超出后停止继续调用模型。 */
    private int maxTokensPerRun = 12000;

    /** 单次 Agent run 的最大轮数（保护性上限，防止死循环）。 */
    private int maxRounds = 8;

    /** 每租户每分钟允许的 Agent run 数（0 表示不限流）。 */
    private int rateLimitPerMinutePerTenant = 60;

    /** 模型调用失败最大尝试次数（含首次；1 表示不重试）。 */
    private int retryMaxAttempts = 2;

    /** 重试退避基数（毫秒），第 n 次重试等待 backoff * 2^(n-1)。 */
    private int retryBackoffMs = 200;

    /** 熔断滑动窗口大小（最近 N 次模型调用结果）。 */
    private int circuitWindowSize = 10;

    /** 窗口内失败次数达到该阈值即熔断打开。 */
    private int circuitFailureThreshold = 5;

    /** 熔断打开后多久进入半开探测（毫秒）。 */
    private int circuitOpenMs = 30000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getMaxConcurrentRuns() { return maxConcurrentRuns; }
    public void setMaxConcurrentRuns(int maxConcurrentRuns) { this.maxConcurrentRuns = maxConcurrentRuns; }

    public int getQueueCapacity() { return queueCapacity; }
    public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }

    public int getRunTimeoutMs() { return runTimeoutMs; }
    public void setRunTimeoutMs(int runTimeoutMs) { this.runTimeoutMs = runTimeoutMs; }

    public int getMaxTokensPerRun() { return maxTokensPerRun; }
    public void setMaxTokensPerRun(int maxTokensPerRun) { this.maxTokensPerRun = maxTokensPerRun; }

    public int getMaxRounds() { return maxRounds; }
    public void setMaxRounds(int maxRounds) { this.maxRounds = maxRounds; }

    public int getRateLimitPerMinutePerTenant() { return rateLimitPerMinutePerTenant; }
    public void setRateLimitPerMinutePerTenant(int rateLimitPerMinutePerTenant) {
        this.rateLimitPerMinutePerTenant = rateLimitPerMinutePerTenant;
    }

    public int getRetryMaxAttempts() { return retryMaxAttempts; }
    public void setRetryMaxAttempts(int retryMaxAttempts) { this.retryMaxAttempts = retryMaxAttempts; }

    public int getRetryBackoffMs() { return retryBackoffMs; }
    public void setRetryBackoffMs(int retryBackoffMs) { this.retryBackoffMs = retryBackoffMs; }

    public int getCircuitWindowSize() { return circuitWindowSize; }
    public void setCircuitWindowSize(int circuitWindowSize) { this.circuitWindowSize = circuitWindowSize; }

    public int getCircuitFailureThreshold() { return circuitFailureThreshold; }
    public void setCircuitFailureThreshold(int circuitFailureThreshold) {
        this.circuitFailureThreshold = circuitFailureThreshold;
    }

    public int getCircuitOpenMs() { return circuitOpenMs; }
    public void setCircuitOpenMs(int circuitOpenMs) { this.circuitOpenMs = circuitOpenMs; }
}
