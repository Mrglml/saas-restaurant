package com.restaurant.saas.framework.security;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import java.util.Arrays;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 接口级 RBAC 拦截器：仅对标注 @RequiresPermission 的 Controller 方法/类生效。
 * 未标注的接口（登录、/api/auth/me、/internal/** 等）不在此校验；/internal/** 由 X-Internal-Token 保护。
 */
public class PermissionInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) return true;
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        HandlerMethod hm = (HandlerMethod) handler;
        RequiresPermission ann = hm.getMethodAnnotation(RequiresPermission.class);
        if (ann == null) {
            ann = AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), RequiresPermission.class);
        }
        if (ann == null) return true;

        // 未登录（无网关透传身份头）→ 40101
        UserContext ctx = UserContextHolder.require();
        if (PermissionMatcher.satisfies(ctx.getPermissions(), ann.value(), ann.logical())) return true;

        throw new BizException(ErrorCode.FORBIDDEN,
                "缺少权限点: " + PermissionMatcher.describe(Arrays.asList(ann.value())));
    }
}
