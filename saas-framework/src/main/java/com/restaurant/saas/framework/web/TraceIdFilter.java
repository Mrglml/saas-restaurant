package com.restaurant.saas.framework.web;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.context.TraceIdHolder;
import java.io.IOException;
import java.util.UUID;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.slf4j.MDC;

/** 透传或生成 X-Trace-Id，写入响应头与 MDC。 */
public class TraceIdFilter implements Filter {
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        String traceId = req.getHeader(HeaderNames.TRACE_ID);
        if (traceId == null || traceId.trim().isEmpty()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        TraceIdHolder.set(traceId);
        MDC.put("traceId", traceId);
        resp.setHeader(HeaderNames.TRACE_ID, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            TraceIdHolder.clear();
            MDC.remove("traceId");
        }
    }
}
