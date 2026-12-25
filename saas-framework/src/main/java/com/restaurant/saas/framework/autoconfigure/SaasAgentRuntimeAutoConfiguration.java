package com.restaurant.saas.framework.autoconfigure;

import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.runtime.AgentRuntime;
import com.restaurant.saas.framework.ai.runtime.AgentRuntimeEndpoint;
import com.restaurant.saas.framework.ai.runtime.AgentRuntimeProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 生产级 Agent 运行时自动装配：默认开启（saas.ai.runtime.enabled 缺省为 true），
 * 关闭后不注册 Bean，业务回退为未接治理层的同步直连调用。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "saas.ai.runtime.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(AgentRuntimeProperties.class)
public class SaasAgentRuntimeAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public AgentRuntime saasAgentRuntime(AgentRuntimeProperties props, LlmClient llmClient) {
        return new AgentRuntime(props, llmClient);
    }

    /** Actuator 只读端点 /actuator/ai-runtime：暴露运行时计数快照与熔断状态。 */
    @Bean
    @ConditionalOnMissingBean
    public AgentRuntimeEndpoint saasAgentRuntimeEndpoint(AgentRuntime agentRuntime) {
        return new AgentRuntimeEndpoint(agentRuntime);
    }
}
