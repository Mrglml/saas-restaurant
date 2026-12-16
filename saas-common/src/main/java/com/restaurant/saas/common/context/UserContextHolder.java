package com.restaurant.saas.common.context;

import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import java.util.List;

/** ThreadLocal 保存当前请求的用户上下文。 */
public final class UserContextHolder {
    private static final ThreadLocal<UserContext> HOLDER = new ThreadLocal<>();

    private UserContextHolder() {}

    public static void set(UserContext context) { HOLDER.set(context); }
    public static UserContext get() { return HOLDER.get(); }

    public static UserContext require() {
        UserContext ctx = HOLDER.get();
        if (ctx == null || ctx.getTenantId() == null || ctx.getUserId() == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return ctx;
    }

    public static Long getTenantId() { return require().getTenantId(); }
    public static Long getUserId() { return require().getUserId(); }
    public static List<Long> getStoreIds() { return require().getStoreIds(); }

    public static void clear() { HOLDER.remove(); }
}
