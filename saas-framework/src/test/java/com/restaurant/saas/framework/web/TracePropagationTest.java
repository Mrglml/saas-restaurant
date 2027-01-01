package com.restaurant.saas.framework.web;

import com.restaurant.saas.common.context.TraceIdHolder;
import com.restaurant.saas.common.constant.HeaderNames;
import feign.RequestTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;

class TracePropagationTest {
    @Test void servletAndFeignShareTraceAndCleanUp() throws Exception {
        MockHttpServletRequest req=new MockHttpServletRequest();
        MockHttpServletResponse resp=new MockHttpServletResponse();
        req.addHeader(HeaderNames.TRACE_ID,"order-101");
        new TraceIdFilter().doFilter(req,resp,(a,b)->{
            RequestTemplate out=new RequestTemplate();
            new InternalTokenRequestInterceptor("test").apply(out);
            assertEquals("order-101",out.headers().get(HeaderNames.TRACE_ID).iterator().next());
        });
        assertEquals("order-101",resp.getHeader(HeaderNames.TRACE_ID));
        assertNull(TraceIdHolder.get());
        assertTrue(TraceIdHolder.normalize("invalid trace").matches("[0-9a-f]{32}"));
    }
}
