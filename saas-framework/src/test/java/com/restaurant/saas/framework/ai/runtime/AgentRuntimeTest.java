package com.restaurant.saas.framework.ai.runtime;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.restaurant.saas.common.context.TraceIdHolder;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.LlmException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 生产级 Agent 运行时单元测试：隔离与上下文透传、限流、超时、重试、熔断、预算、防重入、回滚开关。 */
class AgentRuntimeTest {

    private static ArrayNode arr() {
        return JsonNodeFactory.instance.arrayNode();
    }

    private static LlmClient.ChatResult text(String content, int tokens) {
        return new LlmClient.ChatResult(content, Collections.emptyList(), tokens);
    }

    @Test
    void propagatesUserContextAndTraceIdIntoIsolatedWorkerThread() {
        UserContext ctx = new UserContext();
        ctx.setTenantId(1L);
        ctx.setUserId(2L);
        ctx.setUsername("u");
        UserContextHolder.set(ctx);
        TraceIdHolder.set("trace-123");
        AgentRuntime rt = new AgentRuntime(new AgentRuntimeProperties(), mock(LlmClient.class));
        try {
            String[] observed = new String[3];
            String result = rt.execute(1L, null, session -> {
                observed[0] = String.valueOf(UserContextHolder.get() == ctx);
                observed[1] = TraceIdHolder.get();
                observed[2] = Thread.currentThread().getName();
                return "ok";
            });
            assertThat(result).isEqualTo("ok");
            assertThat(observed[0]).isEqualTo("true");
            assertThat(observed[1]).isEqualTo("trace-123");
            assertThat(observed[2]).startsWith("saas-agent-");
        } finally {
            UserContextHolder.clear();
            TraceIdHolder.clear();
            rt.close();
        }
    }

    @Test
    void rejectsWhenTenantRateLimitExceededButOtherTenantUnaffected() {
        AgentRuntimeProperties props = new AgentRuntimeProperties();
        props.setRateLimitPerMinutePerTenant(2);
        AgentRuntime rt = new AgentRuntime(props, mock(LlmClient.class));
        try {
            String a = rt.execute(1L, null, s -> "a");
            String b = rt.execute(1L, null, s -> "b");
            assertThat(a).isEqualTo("a");
            assertThat(b).isEqualTo("b");
            assertThatThrownBy(() -> rt.execute(1L, null, s -> "c"))
                    .isInstanceOf(BizException.class)
                    .hasMessageContaining("频繁");
            String d = rt.execute(2L, null, s -> "d");
            assertThat(d).isEqualTo("d");
            assertThat(rt.metrics().getRateLimitedRuns()).isEqualTo(1);
        } finally {
            rt.close();
        }
    }

    @Test
    void timesOutRunAndCountsTimeoutMetric() {
        AgentRuntimeProperties props = new AgentRuntimeProperties();
        props.setRunTimeoutMs(150);
        AgentRuntime rt = new AgentRuntime(props, mock(LlmClient.class));
        try {
            assertThatThrownBy(() -> rt.execute(1L, null, s -> {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "late";
            })).isInstanceOf(BizException.class).hasMessageContaining("超时");
            assertThat(rt.metrics().getTimeoutRuns()).isEqualTo(1);
        } finally {
            rt.close();
        }
    }

    @Test
    void retriesTransientModelFailureThenSucceeds() {
        AgentRuntimeProperties props = new AgentRuntimeProperties();
        props.setRetryMaxAttempts(2);
        props.setRetryBackoffMs(0);
        LlmClient llm = mock(LlmClient.class);
        when(llm.chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenThrow(new LlmException("临时失败"))
                .thenReturn(text("ok", 10));
        AgentRuntime rt = new AgentRuntime(props, llm);
        try {
            String out = rt.execute(1L, null, s -> s.chat("sys", arr(), arr()).getContent());
            assertThat(out).isEqualTo("ok");
            assertThat(rt.metrics().getLlmCalls()).isEqualTo(2);
            assertThat(rt.metrics().getLlmRetries()).isEqualTo(1);
            assertThat(rt.metrics().getTotalTokens()).isEqualTo(10);
        } finally {
            rt.close();
        }
    }

    @Test
    void opensCircuitAfterThresholdAndSkipsModelCall() {
        AgentRuntimeProperties props = new AgentRuntimeProperties();
        props.setRetryMaxAttempts(1);
        props.setCircuitWindowSize(3);
        props.setCircuitFailureThreshold(2);
        LlmClient llm = mock(LlmClient.class);
        when(llm.chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenThrow(new LlmException("down"));
        AgentRuntime rt = new AgentRuntime(props, llm);
        try {
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> rt.execute(1L, null, s -> s.chat("sys", arr(), arr()).getContent()))
                        .isInstanceOf(LlmException.class);
            }
            assertThat(rt.circuitState()).isEqualTo(AgentCircuitBreaker.State.OPEN);

            long callsBefore = rt.metrics().getLlmCalls();
            assertThatThrownBy(() -> rt.execute(1L, null, s -> s.chat("sys", arr(), arr()).getContent()))
                    .isInstanceOf(AgentCircuitOpenException.class);
            // 熔断打开后不再打下游模型
            assertThat(rt.metrics().getLlmCalls()).isEqualTo(callsBefore);
            assertThat(rt.metrics().getCircuitOpenSkips()).isEqualTo(1);
        } finally {
            rt.close();
        }
    }

    @Test
    void stopsWhenTokenBudgetExhausted() {
        AgentRuntimeProperties props = new AgentRuntimeProperties();
        props.setMaxTokensPerRun(100);
        LlmClient llm = mock(LlmClient.class);
        when(llm.chatWithTools(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(text("first", 150));
        AgentRuntime rt = new AgentRuntime(props, llm);
        try {
            assertThatThrownBy(() -> rt.execute(1L, null, s -> {
                s.chat("sys", arr(), arr()); // 消耗 150，超出预算 100
                s.chat("sys", arr(), arr()); // 应被预算拦截
                return "never";
            })).isInstanceOf(AgentBudgetExceededException.class);
            assertThat(rt.metrics().getBudgetExceeded()).isEqualTo(1);
        } finally {
            rt.close();
        }
    }

    @Test
    void rejectsConcurrentDuplicateIdempotencyKey() throws Exception {
        AgentRuntime rt = new AgentRuntime(new AgentRuntimeProperties(), mock(LlmClient.class));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = caller.submit(() -> rt.execute(1L, "key-1", s -> {
                started.countDown();
                try {
                    release.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "done";
            }));
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> rt.execute(1L, "key-1", s -> "dup"))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> assertThat(((BizException) e).getCode()).isEqualTo(40909));

            release.countDown();
            assertThat(first.get(2, TimeUnit.SECONDS)).isEqualTo("done");

            // 完成后同 key 可再次执行
            String again = rt.execute(1L, "key-1", s -> "again");
            assertThat(again).isEqualTo("again");
            assertThat(rt.metrics().getDuplicateRuns()).isEqualTo(1);
        } finally {
            caller.shutdownNow();
            rt.close();
        }
    }

    @Test
    void disabledRuntimeRunsInlineOnCallerThread() {
        AgentRuntimeProperties props = new AgentRuntimeProperties();
        props.setEnabled(false);
        AgentRuntime rt = new AgentRuntime(props, mock(LlmClient.class));
        try {
            String threadName = rt.execute(1L, null, s -> Thread.currentThread().getName());
            assertThat(threadName).doesNotStartWith("saas-agent-");
            assertThat(rt.metrics().getStartedRuns()).isZero();
        } finally {
            rt.close();
        }
    }
}
