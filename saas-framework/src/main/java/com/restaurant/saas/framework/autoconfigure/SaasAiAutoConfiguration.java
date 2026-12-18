package com.restaurant.saas.framework.autoconfigure;

import com.restaurant.saas.framework.ai.AiProperties;
import com.restaurant.saas.framework.ai.LlmClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** AI 公共能力自动装配：绑定 saas.ai.* 配置并提供 LlmClient（业务服务不依赖 Spring AI 等外部 SDK）。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AiProperties.class)
public class SaasAiAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public LlmClient saasLlmClient(AiProperties props) {
        return new LlmClient(props);
    }
}
