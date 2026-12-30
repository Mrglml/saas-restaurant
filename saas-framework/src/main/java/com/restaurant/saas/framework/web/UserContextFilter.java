package com.restaurant.saas.framework.web;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

/** 从网关注入的请求头重建 UserContext；未登录请求不设置，交给业务/权限校验拒绝。 */
public class UserContextFilter implements Filter {
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        String userId = req.getHeader(HeaderNames.USER_ID);
        String tenantId = req.getHeader(HeaderNames.TENANT_ID);
        try {
            if (StringUtils.hasText(userId) && StringUtils.hasText(tenantId)) {
                UserContext ctx = new UserContext();
                ctx.setUserId(Long.valueOf(userId));
                ctx.setTenantId(Long.valueOf(tenantId));
                ctx.setUsername(req.getHeader(HeaderNames.USERNAME));
                ctx.setRoleCodes(splitStrings(req.getHeader(HeaderNames.ROLE_CODES)));
                String brandId = req.getHeader(HeaderNames.BRAND_ID);
                if (StringUtils.hasText(brandId)) ctx.setBrandId(Long.valueOf(brandId));
                ctx.setStoreIds(splitLongs(req.getHeader(HeaderNames.STORE_IDS)));
                ctx.setTenantMode(req.getHeader(HeaderNames.TENANT_MODE));
                ctx.setDataScope(req.getHeader(HeaderNames.DATA_SCOPE));
                ctx.setPermissions(splitStrings(req.getHeader(HeaderNames.PERMISSIONS)));
                UserContextHolder.set(ctx);
            }
            chain.doFilter(request, response);
        } finally {
            UserContextHolder.clear();
        }
    }

    private List<String> splitStrings(String raw) {
        List<String> out = new ArrayList<>();
        if (!StringUtils.hasText(raw)) return out;
        for (String s : raw.split(",")) {
            if (StringUtils.hasText(s)) out.add(s.trim());
        }
        return out;
    }

    private List<Long> splitLongs(String raw) {
        List<Long> out = new ArrayList<>();
        if (!StringUtils.hasText(raw)) return out;
        for (String s : raw.split(",")) {
            if (StringUtils.hasText(s)) out.add(Long.valueOf(s.trim()));
        }
        return out;
    }
}
