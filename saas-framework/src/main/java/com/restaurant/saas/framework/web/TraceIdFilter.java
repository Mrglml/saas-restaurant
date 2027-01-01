package com.restaurant.saas.framework.web;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.context.TraceIdHolder;
import java.io.IOException;
import org.springframework.web.servlet.HandlerMapping;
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
        long start=System.nanoTime();
        String traceId=TraceIdHolder.normalize(req.getHeader(HeaderNames.TRACE_ID));
        TraceIdHolder.set(traceId);
        MDC.put("traceId", traceId);
        resp.setHeader(HeaderNames.TRACE_ID, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            Object route=req.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if(!req.getRequestURI().startsWith("/actuator")) {
                org.slf4j.LoggerFactory.getLogger(TraceIdFilter.class).info(
                        "http trace={} method={} route={} status={} elapsedMs={}",traceId,req.getMethod(),
                        route==null?"unmatched":route,resp.getStatus(),(System.nanoTime()-start)/1_000_000);
            }
            TraceIdHolder.clear();
            MDC.remove("traceId");
        }
    }
}
