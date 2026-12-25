package com.restaurant.saas.framework.ai.runtime;

import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Agent 运行时观测端点：GET /actuator/ai-runtime。
 * 返回 {@link AgentRuntimeMetrics#snapshot()} 全部计数与当前熔断状态，供运维/监控查看运行、拒绝、重试、熔断与 Token 消耗。
 */
@Endpoint(id = "ai-runtime")
public class AgentRuntimeEndpoint {

    private final AgentRuntime runtime;

    public AgentRuntimeEndpoint(AgentRuntime runtime) {
        this.runtime = runtime;
    }

    @ReadOperation
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>(runtime.metrics().snapshot());
        out.put("circuitState", runtime.circuitState().name());
        return out;
    }
}
