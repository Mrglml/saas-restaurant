package com.restaurant.saas.framework.ai.runtime;

/** 单次 Agent 运行的 Token 预算已用尽，应停止继续调用模型并回报结果。 */
public class AgentBudgetExceededException extends RuntimeException {
    public AgentBudgetExceededException(String message) {
        super(message);
    }
}
