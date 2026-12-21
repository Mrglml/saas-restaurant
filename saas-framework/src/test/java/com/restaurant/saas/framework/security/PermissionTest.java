package com.restaurant.saas.framework.security;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.autoconfigure.SaasPermissionAutoConfiguration;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** 接口级 RBAC：@RequiresPermission 注解 + 权限点匹配器 + MVC 拦截器 + 自动装配。 */
class PermissionTest {

    @SuppressWarnings("unused")
    static class DemoController {
        public void open() {}

        @RequiresPermission("member:member:list")
        public void list() {}

        @RequiresPermission(value = {"member:member:list", "member:member:write"}, logical = Logical.AND)
        public void andList() {}

        @RequiresPermission(value = {"member:member:list", "trade:order:list"}, logical = Logical.OR)
        public void orList() {}
    }

    @RequiresPermission("system:user:list")
    @SuppressWarnings("unused")
    static class AdminController {
        public void inherited() {}
    }

    private final PermissionInterceptor interceptor = new PermissionInterceptor();

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    private HandlerMethod handler(Class<?> type, String method) throws Exception {
        Method m = type.getMethod(method);
        return new HandlerMethod(type.getDeclaredConstructor().newInstance(), m);
    }

    private void login(String... permissions) {
        UserContext ctx = new UserContext();
        ctx.setUserId(1L);
        ctx.setTenantId(1L);
        ctx.setPermissions(Arrays.asList(permissions));
        UserContextHolder.set(ctx);
    }

    @Test
    @DisplayName("权限点匹配：精确、* 全通、前缀:* 通配")
    void matcherRules() {
        assertThat(PermissionMatcher.has(Collections.singletonList("*"), "member:member:list")).isTrue();
        assertThat(PermissionMatcher.has(Arrays.asList("member:member:list"), "member:member:list")).isTrue();
        assertThat(PermissionMatcher.has(Arrays.asList("member:*"), "member:member:list")).isTrue();
        assertThat(PermissionMatcher.has(Arrays.asList("member:*"), "marketing:activity:list")).isFalse();
        assertThat(PermissionMatcher.has(Arrays.asList("member:member:*"), "member:member:list")).isTrue();
        assertThat(PermissionMatcher.has(Arrays.asList("member:member:list"), "member:member:write")).isFalse();
        assertThat(PermissionMatcher.has(Collections.emptyList(), "member:member:list")).isFalse();
        assertThat(PermissionMatcher.has(null, "member:member:list")).isFalse();
        // 空需求视为不需要权限
        assertThat(PermissionMatcher.has(Collections.emptyList(), "")).isTrue();

        assertThat(PermissionMatcher.satisfies(Arrays.asList("a"), new String[]{"b", "a"}, Logical.OR)).isTrue();
        assertThat(PermissionMatcher.satisfies(Arrays.asList("a"), new String[]{"a", "b"}, Logical.AND)).isFalse();
        assertThat(PermissionMatcher.satisfies(Arrays.asList("a", "b"), new String[]{"a", "b"}, Logical.AND)).isTrue();
    }

    @Test
    @DisplayName("未标注权限点的方法/非 HandlerMethod/OPTIONS 预检直接放行（未登录也不拦截）")
    void openEndpointsPassThrough() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/demo/open");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(req, resp, handler(DemoController.class, "open"))).isTrue();
        assertThat(interceptor.preHandle(req, resp, new Object())).isTrue();

        MockHttpServletRequest options = new MockHttpServletRequest("OPTIONS", "/api/demo/list");
        assertThat(interceptor.preHandle(options, resp, handler(DemoController.class, "list"))).isTrue();
    }

    @Test
    @DisplayName("未登录调用受保护接口 → 40101；已登录无权限 → 40301（含缺失权限点文案）")
    void unauthorizedAndForbidden() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/demo/list");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        HandlerMethod hm = handler(DemoController.class, "list");

        BizException unauth = catchThrowableOfType(() -> interceptor.preHandle(req, resp, hm), BizException.class);
        assertThat(unauth.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());

        login("marketing:activity:list");
        BizException forbidden = catchThrowableOfType(() -> interceptor.preHandle(req, resp, hm), BizException.class);
        assertThat(forbidden.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(forbidden.getMessage()).contains("member:member:list");
    }

    @Test
    @DisplayName("精确匹配、* 全通、前缀通配（member:*）均通过；不匹配前缀仍 40301")
    void permissionVariants() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/demo/list");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        HandlerMethod hm = handler(DemoController.class, "list");

        login("member:member:list");
        assertThat(interceptor.preHandle(req, resp, hm)).isTrue();

        login("*");
        assertThat(interceptor.preHandle(req, resp, hm)).isTrue();

        login("member:*");
        assertThat(interceptor.preHandle(req, resp, hm)).isTrue();

        login("trade:*");
        assertThat(catchThrowableOfType(() -> interceptor.preHandle(req, resp, hm), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("多权限点：AND 需全部满足，OR 任一满足；类级注解对方法生效")
    void logicalCombinationAndClassAnnotation() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/demo");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        login("member:member:list");
        HandlerMethod andHm = handler(DemoController.class, "andList");
        assertThat(catchThrowableOfType(() -> interceptor.preHandle(req, resp, andHm), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
        login("member:member:list", "member:member:write");
        assertThat(interceptor.preHandle(req, resp, andHm)).isTrue();

        HandlerMethod orHm = handler(DemoController.class, "orList");
        login("trade:order:list");
        assertThat(interceptor.preHandle(req, resp, orHm)).isTrue();
        login("member:member:list");
        assertThat(interceptor.preHandle(req, resp, orHm)).isTrue();
        login("product:*");
        assertThat(catchThrowableOfType(() -> interceptor.preHandle(req, resp, orHm), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        HandlerMethod classHm = handler(AdminController.class, "inherited");
        login("system:user:list");
        assertThat(interceptor.preHandle(req, resp, classHm)).isTrue();
        login("member:*");
        assertThat(catchThrowableOfType(() -> interceptor.preHandle(req, resp, classHm), BizException.class).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("自动装配：Servlet 上下文注册拦截器与 WebMvcConfigurer")
    void autoConfigurationRegistersInterceptor() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SaasPermissionAutoConfiguration.class))
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(HandlerInterceptor.class);
                    assertThat(ctx).hasSingleBean(WebMvcConfigurer.class);
                    assertThat(ctx.getBean(HandlerInterceptor.class)).isInstanceOf(PermissionInterceptor.class);
                });
    }
}
