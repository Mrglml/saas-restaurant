package com.restaurant.saas.member.service;

import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** 会员规则 key 与取值校验（docs/08 §7.1）。 */
public final class RuleValueValidator {

    public static final String MEMBER_DISCOUNT = "MEMBER.DISCOUNT";
    public static final String POINT_EARN_PER_YUAN = "POINT.EARN_PER_YUAN";
    public static final String POINT_MAX_DEDUCT_RATE = "POINT.MAX_DEDUCT_RATE";
    public static final String POINT_DEDUCT_PER_POINT = "POINT.DEDUCT_PER_POINT";
    public static final String POINT_EXPIRE_DAYS = "POINT.EXPIRE_DAYS";
    public static final String GROWTH_PER_YUAN = "GROWTH.PER_YUAN";
    public static final String SIGN_IN_POINTS = "SIGN_IN.POINTS";

    private static final Set<String> KEYS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            MEMBER_DISCOUNT, POINT_EARN_PER_YUAN, POINT_MAX_DEDUCT_RATE, POINT_DEDUCT_PER_POINT,
            POINT_EXPIRE_DAYS, GROWTH_PER_YUAN, SIGN_IN_POINTS)));

    private static final Pattern DECIMAL_2 = Pattern.compile("^\\d+(\\.\\d{1,2})?$");
    private static final Pattern INTEGER = Pattern.compile("^\\d+$");
    private static final Pattern SCOPE_TYPES = Pattern.compile("^(TENANT|BRAND|STORE)$");

    private RuleValueValidator() {}

    public static Set<String> keys() {
        return KEYS;
    }

    public static boolean isSupportedKey(String key) {
        return key != null && KEYS.contains(key);
    }

    public static void checkScopeType(String scopeType) {
        if (scopeType == null || !SCOPE_TYPES.matcher(scopeType).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "scopeType 仅支持 TENANT/BRAND/STORE");
        }
    }

    /** 校验失败抛 40001，消息带 ruleKey 便于前端定位。 */
    public static void validate(String key, String value) {
        if (!isSupportedKey(key)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持的 ruleKey: " + key);
        }
        if (value == null || value.trim().isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, key + " 取值不能为空");
        }
        String v = value.trim();
        switch (key) {
            case MEMBER_DISCOUNT:
                checkDecimal(key, v, new BigDecimal("0.50"), new BigDecimal("1.00"));
                return;
            case POINT_MAX_DEDUCT_RATE:
                checkDecimal(key, v, new BigDecimal("0.00"), new BigDecimal("1.00"));
                return;
            case POINT_DEDUCT_PER_POINT:
                checkDecimal(key, v, new BigDecimal("0.01"), new BigDecimal("1.00"));
                return;
            case POINT_EARN_PER_YUAN:
            case GROWTH_PER_YUAN:
            case SIGN_IN_POINTS:
                checkInt(key, v, 0, 100);
                return;
            case POINT_EXPIRE_DAYS:
                checkInt(key, v, 0, 3650);
                return;
            default:
                throw new BizException(ErrorCode.BAD_REQUEST, "不支持的 ruleKey: " + key);
        }
    }

    private static void checkDecimal(String key, String v, BigDecimal min, BigDecimal max) {
        if (!DECIMAL_2.matcher(v).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, key + " 必须为最多两位小数的数字");
        }
        BigDecimal d = new BigDecimal(v);
        if (d.compareTo(min) < 0 || d.compareTo(max) > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    key + " 取值范围 " + min.toPlainString() + " ~ " + max.toPlainString());
        }
    }

    private static void checkInt(String key, String v, int min, int max) {
        if (!INTEGER.matcher(v).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, key + " 必须为整数");
        }
        long n = Long.parseLong(v);
        if (n < min || n > max) {
            throw new BizException(ErrorCode.BAD_REQUEST, key + " 取值范围 " + min + " ~ " + max);
        }
    }
}
