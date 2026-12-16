package com.restaurant.saas.common.util;

/** 脱敏工具：日志与返回不允许出现完整手机号/令牌。 */
public final class MaskUtil {
    private MaskUtil() {}

    public static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) return phone == null ? "" : phone;
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    public static String maskToken(String token) {
        if (token == null || token.length() < 16) return "***";
        return token.substring(0, 8) + "...";
    }
}
