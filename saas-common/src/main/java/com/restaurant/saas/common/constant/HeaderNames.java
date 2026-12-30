package com.restaurant.saas.common.constant;

/** 网关与下游服务之间透传的请求头。 */
public final class HeaderNames {
    public static final String AUTHORIZATION = "Authorization";
    public static final String TRACE_ID = "X-Trace-Id";
    public static final String USER_ID = "X-User-Id";
    public static final String TENANT_ID = "X-Tenant-Id";
    public static final String USERNAME = "X-Username";
    public static final String ROLE_CODES = "X-Role-Codes";
    public static final String BRAND_ID = "X-Brand-Id";
    public static final String STORE_IDS = "X-Store-Ids";
    public static final String TENANT_MODE = "X-Tenant-Mode";
    public static final String DATA_SCOPE = "X-Data-Scope";
    public static final String PERMISSIONS = "X-Permissions";
    public static final String INTERNAL_TOKEN = "X-Internal-Token";
    public static final String BEARER_PREFIX = "Bearer ";

    private HeaderNames() {}
}
