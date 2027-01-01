package com.restaurant.saas.common.context;

/** 链路追踪 ID，过滤器写入、响应体与日志读取。 */
public final class TraceIdHolder {
    private static final ThreadLocal<String> HOLDER = new ThreadLocal<>();
    private TraceIdHolder() {}
    public static void set(String traceId) { HOLDER.set(traceId); }
    public static String normalize(String value) {
        return value!=null && value.matches("[a-zA-Z0-9._:-]{1,64}") ? value :
                java.util.UUID.randomUUID().toString().replace("-","");
    }
    public static String get() { return HOLDER.get(); }
    public static void clear() { HOLDER.remove(); }
}
