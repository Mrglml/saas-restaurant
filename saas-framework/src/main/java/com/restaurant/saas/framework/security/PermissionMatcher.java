package com.restaurant.saas.framework.security;

import java.util.Collection;
import java.util.List;
import org.springframework.util.StringUtils;

/** 权限点匹配：持有 `*` 全部通过；`前缀:*` 匹配该前缀子权限；其余精确匹配。 */
public final class PermissionMatcher {

    private PermissionMatcher() {}

    public static boolean has(Collection<String> granted, String required) {
        if (!StringUtils.hasText(required)) return true;
        if (granted == null || granted.isEmpty()) return false;
        for (String g : granted) {
            if (StringUtils.hasText(g) && matches(g.trim(), required.trim())) return true;
        }
        return false;
    }

    /** 按 OR/AND 组合校验一组权限点。 */
    public static boolean satisfies(Collection<String> granted, String[] required, Logical logical) {
        if (required == null || required.length == 0) return true;
        if (logical == Logical.AND) {
            for (String r : required) {
                if (!has(granted, r)) return false;
            }
            return true;
        }
        for (String r : required) {
            if (has(granted, r)) return true;
        }
        return false;
    }

    public static boolean matches(String granted, String required) {
        if ("*".equals(granted)) return true;
        if (granted.equals(required)) return true;
        if (granted.endsWith(":*")) {
            String prefix = granted.substring(0, granted.length() - 1); // 保留冒号
            return required.startsWith(prefix);
        }
        return false;
    }

    public static String describe(List<String> required) {
        return required == null ? "" : String.join(",", required);
    }
}
