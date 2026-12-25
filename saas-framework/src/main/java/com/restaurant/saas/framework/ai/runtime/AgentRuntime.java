package com.restaurant.saas.framework.ai.runtime;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.restaurant.saas.common.context.TraceIdHolder;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.LlmException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 生产级 Agent 运行时（执行治理层）：
 * <ol>
 *   <li><b>线程池隔离</b>：Agent 在专用有界线程池执行，不占用 Web 请求线程，UserContext / TraceId 自动透传；</li>
 *   <li><b>租户限流</b>：每租户每分钟运行次数上限，防刷防成本转嫁；</li>
 *   <li><b>并发幂等</b>：同租户 + 幂等键在途重复提交直接拒绝（IDEMPOTENT_PROCESSING），防重复发券等副作用；</li>
 *   <li><b>超时与预算</b>：整次 run 有总 deadline，模型调用受 Token 预算与最大轮数约束；</li>
 *   <li><b>重试与熔断</b>：模型瞬时失败指数退避重试，连续失败熔断并快速失败，交由业务走内置规则降级；</li>
 *   <li><b>可观测</b>：运行 / 失败 / 超时 / 拒绝 / 重试 / 熔断 / Token 指标快照。</li>
 * </ol>
 * 业务 Agent 把"多轮工具调用循环"包进 {@link #execute}，把直接调用 {@code llmClient.chatWithTools} 换成
 * {@link Session#chat} 即可获得上述治理能力；未接入时行为不变。
 */
public class AgentRuntime implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AgentRuntime.class);

    private final AgentRuntimeProperties props;
    private final LlmClient llmClient;
    private final AgentCircuitBreaker circuitBreaker;
    private final TenantRateLimiter rateLimiter;
    private final AgentRuntimeMetrics metrics = new AgentRuntimeMetrics();
    private final ThreadPoolExecutor pool;
    private final ConcurrentHashMap<String, Boolean> inflight = new ConcurrentHashMap<>();

    public AgentRuntime(AgentRuntimeProperties props, LlmClient llmClient) {
        this.props = props == null ? new AgentRuntimeProperties() : props;
        this.llmClient = llmClient;
        this.circuitBreaker = new AgentCircuitBreaker(
                this.props.getCircuitWindowSize(),
                this.props.getCircuitFailureThreshold(),
                this.props.getCircuitOpenMs(),
                System::currentTimeMillis);
        this.rateLimiter = new TenantRateLimiter(this.props.getRateLimitPerMinutePerTenant(), System::currentTimeMillis);
        int concurrency = Math.max(1, this.props.getMaxConcurrentRuns());
        this.pool = new ThreadPoolExecutor(
                concurrency, concurrency,
                60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(Math.max(1, this.props.getQueueCapacity())),
                new NamedThreadFactory("saas-agent-"),
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** 一次 Agent 运行任务：拿到本次 run 的会话（上下文 + 受治理的模型调用）。 */
    @FunctionalInterface
    public interface AgentTask<T> {
        T run(Session session);
    }

    /** 本次 run 的会话视图：业务循环用它拿上下文与调用模型。 */
    public interface Session {
        AgentRunContext context();

        LlmClient.ChatResult chat(String systemPrompt, ArrayNode messages, ArrayNode tools);
    }

    /**
     * 在治理层内执行一次 Agent run。
     *
     * @param tenantId       租户 ID（来自 UserContext，限流与隔离键）
     * @param idempotencyKey 可选并发幂等键；同租户同 key 在途重复提交会被拒绝
     * @param task           业务多轮工具调用逻辑
     */
    public <T> T execute(Long tenantId, String idempotencyKey, AgentTask<T> task) {
        if (task == null) throw new BizException(ErrorCode.BAD_REQUEST, "Agent 任务不能为空");
        if (!props.isEnabled()) {
            // 关闭运行时：同线程直通执行，便于回滚
            AgentRunContext ctx = new AgentRunContext(tenantId,
                    System.currentTimeMillis() + Math.max(1, props.getRunTimeoutMs()),
                    props.getMaxTokensPerRun(), props.getMaxRounds());
            return task.run(new DefaultSession(ctx));
        }
        if (tenantId == null) throw new BizException(ErrorCode.UNAUTHORIZED, "缺少租户上下文");

        // 1) 租户限流
        if (props.getRateLimitPerMinutePerTenant() > 0 && !rateLimiter.tryAcquire(tenantId)) {
            metrics.runRateLimited();
            throw new BizException(ErrorCode.RATE_LIMITED, "AI 请求过于频繁，请稍后再试");
        }

        // 2) 并发幂等（同租户 + 幂等键仅允许一个在途）
        String dedupeKey = null;
        if (idempotencyKey != null && !idempotencyKey.trim().isEmpty()) {
            dedupeKey = tenantId + ":" + idempotencyKey.trim();
            if (inflight.putIfAbsent(dedupeKey, Boolean.TRUE) != null) {
                metrics.runDuplicate();
                throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "相同请求处理中，请勿重复提交");
            }
        }

        metrics.runStarted();
        final UserContext userContext = UserContextHolder.get();
        final String traceId = TraceIdHolder.get();
        final AgentRunContext ctx = new AgentRunContext(tenantId,
                System.currentTimeMillis() + Math.max(1, props.getRunTimeoutMs()),
                props.getMaxTokensPerRun(), props.getMaxRounds());

        Future<T> future;
        try {
            future = pool.submit(new Callable<T>() {
                @Override
                public T call() {
                    try {
                        if (userContext != null) UserContextHolder.set(userContext);
                        if (traceId != null) TraceIdHolder.set(traceId);
                        return task.run(new DefaultSession(ctx));
                    } finally {
                        UserContextHolder.clear();
                        TraceIdHolder.clear();
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            metrics.runRejected();
            releaseDedupe(dedupeKey);
            throw new BizException(ErrorCode.SERVICE_BUSY, "AI 服务繁忙，请稍后再试");
        }

        try {
            T result = future.get(Math.max(1, props.getRunTimeoutMs()), TimeUnit.MILLISECONDS);
            metrics.runSucceeded();
            return result;
        } catch (TimeoutException e) {
            future.cancel(true);
            metrics.runTimeout();
            log.warn("[AgentRuntime] run 超时 tenantId={} runId={} timeoutMs={}", tenantId, ctx.getRunId(), props.getRunTimeoutMs());
            throw new BizException(ErrorCode.SERVICE_BUSY, "AI 处理超时，请稍后再试");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            metrics.runFailed();
            throw new BizException(ErrorCode.SERVICE_BUSY, "AI 处理被中断");
        } catch (ExecutionException e) {
            metrics.runFailed();
            Throwable cause = e.getCause();
            if (cause instanceof BizException) throw (BizException) cause;
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new BizException(ErrorCode.INTERNAL_ERROR, "AI 处理失败");
        } finally {
            releaseDedupe(dedupeKey);
        }
    }

    private void releaseDedupe(String dedupeKey) {
        if (dedupeKey != null) inflight.remove(dedupeKey);
    }

    /**
     * 受治理的模型调用：熔断 → 预算/截止检查 → 调用 → 成功记账；失败按指数退避重试，最终失败计入熔断窗口。
     * 熔断打开时抛 {@link AgentCircuitOpenException}，预算用尽抛 {@link AgentBudgetExceededException}，
     * 其余模型失败抛 {@link LlmException}，业务循环捕获后走降级规则路径。
     */
    LlmClient.ChatResult guardedChat(AgentRunContext ctx, String systemPrompt, ArrayNode messages, ArrayNode tools) {
        if (!circuitBreaker.allowRequest()) {
            metrics.circuitOpenSkip();
            throw new AgentCircuitOpenException("AI 服务熔断中，已快速失败转降级");
        }
        if (ctx.budgetExceeded()) {
            metrics.budgetExceeded();
            throw new AgentBudgetExceededException("单次 AI 任务 Token 预算已用尽");
        }
        if (ctx.isExpired()) {
            throw new LlmException("AI 处理超时（已超过本次运行截止时间）");
        }

        int attempts = Math.max(1, props.getRetryMaxAttempts());
        LlmException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (attempt > 1 && ctx.isExpired()) {
                throw new LlmException("AI 处理超时（已超过本次运行截止时间）");
            }
            try {
                metrics.llmCall();
                LlmClient.ChatResult res = llmClient.chatWithTools(systemPrompt, messages, tools);
                circuitBreaker.recordSuccess();
                int tokens = resolveTokens(res, systemPrompt, messages);
                ctx.addTokens(tokens);
                metrics.addTokens(tokens);
                return res;
            } catch (LlmException e) {
                last = e;
                metrics.llmFailure();
                if (attempt < attempts) {
                    metrics.llmRetry();
                    sleepBackoff(attempt);
                } else {
                    circuitBreaker.recordFailure();
                }
            } catch (RuntimeException e) {
                // 非模型瞬时错误（如编程异常）：计入熔断并原样抛出，避免无意义重试
                circuitBreaker.recordFailure();
                throw e;
            }
        }
        throw last == null ? new LlmException("AI 服务调用失败") : last;
    }

    private void sleepBackoff(int attempt) {
        long wait = (long) Math.max(0, props.getRetryBackoffMs()) * (1L << Math.min(attempt - 1, 6));
        if (wait <= 0) return;
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("AI 重试被中断");
        }
    }

    private int resolveTokens(LlmClient.ChatResult res, String systemPrompt, ArrayNode messages) {
        if (res != null && res.getTotalTokens() > 0) return res.getTotalTokens();
        int chars = systemPrompt == null ? 0 : systemPrompt.length();
        if (messages != null) chars += messages.toString().length();
        if (res != null && res.getContent() != null) chars += res.getContent().length();
        return Math.max(1, chars / 2);
    }

    public AgentRuntimeMetrics metrics() {
        return metrics;
    }

    public AgentCircuitBreaker.State circuitState() {
        return circuitBreaker.getState();
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }

    private final class DefaultSession implements Session {
        private final AgentRunContext ctx;

        DefaultSession(AgentRunContext ctx) {
            this.ctx = ctx;
        }

        @Override
        public AgentRunContext context() {
            return ctx;
        }

        @Override
        public LlmClient.ChatResult chat(String systemPrompt, ArrayNode messages, ArrayNode tools) {
            return guardedChat(ctx, systemPrompt, messages, tools);
        }
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final String prefix;
        private final AtomicInteger seq = new AtomicInteger(1);

        NamedThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, prefix + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    }
}
