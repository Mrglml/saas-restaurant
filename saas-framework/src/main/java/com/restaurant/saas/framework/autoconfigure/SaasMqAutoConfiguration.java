package com.restaurant.saas.framework.autoconfigure;

import com.restaurant.saas.framework.mq.MqProducer;
import com.restaurant.saas.framework.mq.MqProperties;
import com.restaurant.saas.framework.mq.RocketMqConsumers;
import com.restaurant.saas.framework.mq.RocketMqProducer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RocketMQ 装配：saas.mq.enabled=true 时创建生产者与消费者注册器；默认关闭（零中间件本地/测试）。
 */
@Configuration
@EnableConfigurationProperties(MqProperties.class)
@ConditionalOnProperty(name = "saas.mq.enabled", havingValue = "true")
public class SaasMqAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(MqProducer.class)
    public MqProducer rocketMqProducer(MqProperties properties,
                                       @Value("${spring.application.name:saas}") String appName) {
        return new RocketMqProducer(properties, appName);
    }

    @Bean
    @ConditionalOnMissingBean(RocketMqConsumers.class)
    public RocketMqConsumers rocketMqConsumers(MqProperties properties,
                                             @Value("${spring.application.name:saas}") String appName) {
        return new RocketMqConsumers(properties, appName);
    }
}
