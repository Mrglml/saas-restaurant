package com.restaurant.saas.framework.autoconfigure;

import com.restaurant.saas.framework.security.PermissionInterceptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 接口级 RBAC 自动装配：注册 @RequiresPermission 拦截器（仅 Servlet MVC 服务；网关 WebFlux 不加载）。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(HandlerInterceptor.class)
public class SaasPermissionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(PermissionInterceptor.class)
    public PermissionInterceptor saasPermissionInterceptor() {
        return new PermissionInterceptor();
    }

    @Bean
    public WebMvcConfigurer saasPermissionWebMvcConfigurer(PermissionInterceptor saasPermissionInterceptor) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(saasPermissionInterceptor).addPathPatterns("/**");
            }
        };
    }
}
