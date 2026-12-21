package com.restaurant.saas.framework.web;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.common.util.JsonUtil;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * 内部接口（/internal/**）共享令牌校验：必须携带与 INTERNAL_TOKEN 一致的 X-Internal-Token，否则 403/40301。
 * 网关不转发 /internal/**；外部请求即便经网关携带该头也会被剥离（AuthGlobalFilter）。
 */
public class InternalTokenFilter implements Filter {

    private final byte[] expected;

    public InternalTokenFilter(String token) {
        this.expected = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        String path = req.getRequestURI();
        String contextPath = req.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        if (!path.startsWith("/internal/")) {
            chain.doFilter(request, response);
            return;
        }
        String actual = req.getHeader(HeaderNames.INTERNAL_TOKEN);
        if (expected.length == 0 || actual == null
                || !MessageDigest.isEqual(expected, actual.getBytes(StandardCharsets.UTF_8))) {
            resp.setStatus(ErrorCode.FORBIDDEN.getHttpStatus());
            resp.setCharacterEncoding("UTF-8");
            resp.setContentType("application/json;charset=UTF-8");
            resp.getWriter().write(JsonUtil.toJson(R.fail(ErrorCode.FORBIDDEN, "内部接口凭证缺失或无效")));
            return;
        }
        chain.doFilter(request, response);
    }
}
