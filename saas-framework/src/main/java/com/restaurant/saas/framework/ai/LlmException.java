package com.restaurant.saas.framework.ai;

/** 大模型调用异常：由业务方决定降级（如回退内置规则解析），不直接暴露给前端。 */
public class LlmException extends RuntimeException {
    public LlmException(String message) {
        super(message);
    }
}
