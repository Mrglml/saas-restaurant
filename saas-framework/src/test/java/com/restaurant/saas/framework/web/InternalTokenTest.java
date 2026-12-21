package com.restaurant.saas.framework.web;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.framework.autoconfigure.SaasInternalSecurityAutoConfiguration;
import feign.RequestInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** 内部令牌：Servlet 过滤器校验 /internal/** 与 Feign 拦截器自动附加请求头。 */
class InternalTokenTest {

    @Test
    @DisplayName("内部接口缺令牌/错令牌/空配置令牌 → 403/40301；正确令牌放行")
    void filterRejectsInvalidToken() throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter("secret-token");

        MockHttpServletRequest noToken = new MockHttpServletRequest("POST", "/internal/member/segments");
        MockHttpServletResponse noTokenResp = new MockHttpServletResponse();
        MockFilterChain chain1 = new MockFilterChain();
        filter.doFilter(noToken, noTokenResp, chain1);
        assertThat(noTokenResp.getStatus()).isEqualTo(403);
        assertThat(noTokenResp.getContentAsString()).contains("40301");
        assertThat(chain1.getRequest()).isNull();

        MockHttpServletRequest wrong = new MockHttpServletRequest("GET", "/internal/org/stores/101");
        wrong.addHeader(HeaderNames.INTERNAL_TOKEN, "secret-tokeX");
        MockHttpServletResponse wrongResp = new MockHttpServletResponse();
        MockFilterChain chain2 = new MockFilterChain();
        filter.doFilter(wrong, wrongResp, chain2);
        assertThat(wrongResp.getStatus()).isEqualTo(403);
        assertThat(chain2.getRequest()).isNull();

        MockHttpServletRequest ok = new MockHttpServletRequest("GET", "/internal/org/stores/101");
        ok.addHeader(HeaderNames.INTERNAL_TOKEN, "secret-token");
        MockHttpServletResponse okResp = new MockHttpServletResponse();
        MockFilterChain chain3 = new MockFilterChain();
        filter.doFilter(ok, okResp, chain3);
        assertThat(okResp.getStatus()).isEqualTo(200);
        assertThat(chain3.getRequest()).isNotNull();

        MockHttpServletRequest blankToken = new MockHttpServletRequest("GET", "/internal/org/stores/101");
        blankToken.addHeader(HeaderNames.INTERNAL_TOKEN, "");
        MockHttpServletResponse blankResp = new MockHttpServletResponse();
        filter.doFilter(blankToken, blankResp, new MockFilterChain());
        assertThat(blankResp.getStatus()).isEqualTo(403);

        InternalTokenFilter emptyConfig = new InternalTokenFilter("");
        MockHttpServletRequest emptyReq = new MockHttpServletRequest("GET", "/internal/org/stores/101");
        emptyReq.addHeader(HeaderNames.INTERNAL_TOKEN, "");
        MockHttpServletResponse emptyResp = new MockHttpServletResponse();
        emptyConfig.doFilter(emptyReq, emptyResp, new MockFilterChain());
        assertThat(emptyResp.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("非 /internal 路径不校验令牌（业务 API 继续走网关 JWT 鉴权）")
    void filterSkipsNonInternalPaths() throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter("secret-token");
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/pay/mock-notify");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, resp, chain);
        assertThat(resp.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    @DisplayName("Feign 拦截器：自动附加 X-Internal-Token，不覆盖已有同名请求头")
    void feignInterceptorAddsToken() {
        InternalTokenRequestInterceptor interceptor = new InternalTokenRequestInterceptor("secret-token");
        feign.RequestTemplate first = new feign.RequestTemplate();
        interceptor.apply(first);
        assertThat(first.headers().get(HeaderNames.INTERNAL_TOKEN)).containsExactly("secret-token");

        feign.RequestTemplate preset = new feign.RequestTemplate();
        preset.header(HeaderNames.INTERNAL_TOKEN, "custom");
        interceptor.apply(preset);
        assertThat(preset.headers().get(HeaderNames.INTERNAL_TOKEN)).containsExactly("custom");
    }

    @Test
    @DisplayName("自动装配：Servlet 上下文注册过滤器并使用 saas.internal.token；Feign 上下文注册拦截器")
    void autoConfigurationRegistersBeans() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SaasInternalSecurityAutoConfiguration.class))
                .withPropertyValues("saas.internal.token=ctx-token")
                .run(ctx -> {
                    FilterRegistrationBean<?> bean = ctx.getBean(FilterRegistrationBean.class);
                    assertThat(bean.getFilter()).isInstanceOf(InternalTokenFilter.class);
                    assertThat(bean.getUrlPatterns()).contains("/*");
                });

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SaasInternalSecurityAutoConfiguration.class))
                .withPropertyValues("saas.internal.token=feign-token")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(RequestInterceptor.class);
                    InternalTokenRequestInterceptor bean = ctx.getBean(InternalTokenRequestInterceptor.class);
                    feign.RequestTemplate t = new feign.RequestTemplate();
                    bean.apply(t);
                    assertThat(t.headers().get(HeaderNames.INTERNAL_TOKEN)).containsExactly("feign-token");
                });
    }
}
