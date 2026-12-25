package com.restaurant.saas.framework.ai.runtime;

import com.restaurant.saas.framework.ai.LlmClient;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 运行时观测端点单元测试：返回全部指标计数、熔断状态，并随 run 计数变化。 */
class AgentRuntimeEndpointTest {

    @Test
    void snapshotExposesMetricsAndCircuitState() {
        AgentRuntime rt = new AgentRuntime(new AgentRuntimeProperties(), mock(LlmClient.class));
        try {
            AgentRuntimeEndpoint endpoint = new AgentRuntimeEndpoint(rt);
            Map<String, Object> before = endpoint.snapshot();
            assertThat(before).containsKeys("startedRuns", "successRuns", "failedRuns", "rejectedRuns", "timeoutRuns",
                    "rateLimitedRuns", "duplicateRuns", "llmCalls", "llmRetries", "llmFailures", "circuitOpenSkips",
                    "budgetExceeded", "totalTokens", "circuitState");
            assertThat(before.get("startedRuns")).isEqualTo(0L);
            assertThat(before.get("circuitState")).isEqualTo("CLOSED");

            rt.execute(1L, null, session -> "ok");

            Map<String, Object> after = endpoint.snapshot();
            assertThat(after.get("startedRuns")).isEqualTo(1L);
            assertThat(after.get("successRuns")).isEqualTo(1L);
            assertThat(after.get("circuitState")).isEqualTo("CLOSED");
        } finally {
            rt.close();
        }
    }
}
