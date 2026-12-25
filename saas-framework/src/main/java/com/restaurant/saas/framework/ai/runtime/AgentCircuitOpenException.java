package com.restaurant.saas.framework.ai.runtime;

/** 熔断打开：本次模型调用被快速失败，调用方应走降级路径（如内置规则规划）。 */
public class AgentCircuitOpenException extends RuntimeException {
    public AgentCircuitOpenException(String message) {
        super(message);
    }
}
