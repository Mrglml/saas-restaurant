package com.restaurant.saas.framework.autoconfigure;

import com.restaurant.saas.framework.redis.DistributedLock;
import com.restaurant.saas.framework.redis.LocalDistributedLock;
import com.restaurant.saas.framework.redis.RedisDistributedLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 能力装配：
 * - saas.redis.enabled=true（需服务引入 spring-boot-starter-data-redis）→ Redis 分布式锁；
 * - 默认 false / 未引入 Redis 客户端 → 本地锁（零中间件即可启动与测试）。
 */
@Configuration
@ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
public class SaasRedisAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SaasRedisAutoConfiguration.class);

    @Bean
    @ConditionalOnProperty(name = "saas.redis.enabled", havingValue = "true")
    public DistributedLock redisDistributedLock(ObjectProvider<StringRedisTemplate> templateProvider) {
        StringRedisTemplate template = templateProvider.getIfAvailable();
        if (template == null) {
            log.warn("[REDIS] saas.redis.enabled=true 但未找到 StringRedisTemplate（检查是否引入 spring-boot-starter-data-redis），降级本地锁");
            return new LocalDistributedLock();
        }
        log.info("[REDIS] 分布式锁启用 Redis 实现（SET NX PX + Lua 释放）");
        return new RedisDistributedLock(template);
    }

    @Bean
    @ConditionalOnMissingBean(DistributedLock.class)
    @ConditionalOnProperty(name = "saas.redis.enabled", havingValue = "false", matchIfMissing = true)
    public DistributedLock localDistributedLock() {
        return new LocalDistributedLock();
    }
}
