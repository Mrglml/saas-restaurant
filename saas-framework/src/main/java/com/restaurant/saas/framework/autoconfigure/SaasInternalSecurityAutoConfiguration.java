package com.restaurant.saas.framework.autoconfigure;

import com.restaurant.saas.framework.web.InternalTokenFilter;
import com.restaurant.saas.framework.web.InternalTokenRequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * 内部接口安全自动装配：
 * 1) Servlet 服务：/internal/** 校验 X-Internal-Token（值取 saas.internal.token，回退环境变量 INTERNAL_TOKEN）；
 * 2) 引入 OpenFeign 的服务：Feign 请求统一附加 X-Internal-Token，实现服务间共享令牌透传。
 */
@Configuration(proxyBeanMethods = false)
public class SaasInternalSecurityAutoConfiguration {

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public FilterRegistrationBean<InternalTokenFilter> saasInternalTokenFilter(
            @Value("${saas.internal.token:${INTERNAL_TOKEN:saas-internal-demo-token}}") String token) {
        FilterRegistrationBean<InternalTokenFilter> bean = new FilterRegistrationBean<>(new InternalTokenFilter(token));
        bean.addUrlPatterns("/*");
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return bean;
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "feign.RequestInterceptor")
    static class FeignInternalTokenConfiguration {

        @Bean
        @ConditionalOnMissingBean(InternalTokenRequestInterceptor.class)
        public InternalTokenRequestInterceptor internalTokenRequestInterceptor(
                @Value("${saas.internal.token:${INTERNAL_TOKEN:saas-internal-demo-token}}") String token) {
            return new InternalTokenRequestInterceptor(token);
        }
    }
}
