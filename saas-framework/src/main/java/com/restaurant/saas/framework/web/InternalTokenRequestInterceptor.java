package com.restaurant.saas.framework.web;

import com.restaurant.saas.common.constant.HeaderNames;
import feign.RequestInterceptor;
import feign.RequestTemplate;

/** 内部 Feign 调用自动附加共享令牌 X-Internal-Token（值来自 saas.internal.token / INTERNAL_TOKEN）。 */
public class InternalTokenRequestInterceptor implements RequestInterceptor {

    private final String token;

    public InternalTokenRequestInterceptor(String token) {
        this.token = token == null ? "" : token;
    }

    @Override
    public void apply(RequestTemplate template) {
        String trace=com.restaurant.saas.common.context.TraceIdHolder.get();
        if(trace!=null) {
            template.removeHeader(HeaderNames.TRACE_ID);
            template.header(HeaderNames.TRACE_ID,trace);
        }
        if (!template.headers().containsKey(HeaderNames.INTERNAL_TOKEN)) {
            template.header(HeaderNames.INTERNAL_TOKEN, token);
        }
    }
}
