package com.restaurant.saas.gateway.filter;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.gateway.client.InfraLogClient;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 操作日志：只记录经网关的写操作（POST/PUT/DELETE/PATCH），
 * 在鉴权过滤器之后执行（拿到 X-User-Id / X-Tenant-Id），响应结束后异步写入 saas-infra。
 */
@Component
public class OperLogGlobalFilter implements GlobalFilter, Ordered {
    private final InfraLogClient infraLogClient;

    public OperLogGlobalFilter(InfraLogClient infraLogClient) {
        this.infraLogClient = infraLogClient;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest req = exchange.getRequest();
        String path = req.getURI().getPath();
        HttpMethod method = req.getMethod();
        if (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method) || HttpMethod.OPTIONS.equals(method)
                || path.startsWith("/api/auth/login") || path.startsWith("/api/pay/mock-notify")
                || path.startsWith("/actuator") || path.startsWith("/internal/")) {
            return chain.filter(exchange);
        }
        long start = System.currentTimeMillis();
        return chain.filter(exchange).doFinally(signal -> {
            try {
                record(exchange, path, method, start);
            } catch (Exception ignored) {
                // 日志埋点异常不影响业务响应
            }
        });
    }

    private void record(ServerWebExchange exchange, String path, HttpMethod method, long start) {
        ServerHttpRequest req = exchange.getRequest();
        ServerHttpResponse resp = exchange.getResponse();
        String query = req.getURI().getRawQuery();
        String uri = path + (query == null || query.isEmpty() ? "" : "?" + query);
        String module = moduleOf(path);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", parseLong(req.getHeaders().getFirst(HeaderNames.TENANT_ID)));
        payload.put("userId", parseLong(req.getHeaders().getFirst(HeaderNames.USER_ID)));
        payload.put("module", module);
        payload.put("action", cut(method.name() + " /" + module + tailOf(path, module), 64));
        payload.put("method", method.name());
        payload.put("uri", uri);
        payload.put("requestSummary", method.name() + " " + uri);
        HttpStatus status = resp.getStatusCode();
        payload.put("responseCode", status == null ? 0 : status.value());
        payload.put("costMs", (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - start));
        payload.put("traceId", req.getHeaders().getFirst(HeaderNames.TRACE_ID));
        payload.put("ip", clientIp(req));
        infraLogClient.recordOperLog(payload);
    }

    /** /api/<module>/... -> module；无模块时归为 gateway。 */
    private static String moduleOf(String path) {
        String p = path.startsWith("/api/") ? path.substring(5) : path.substring(1);
        int slash = p.indexOf('/');
        String seg = slash > 0 ? p.substring(0, slash) : p;
        return cut(seg.isEmpty() ? "gateway" : seg, 32);
    }

    /** 取模块之后的路径片段，用于生成更语义化的 action（如 POST /trade/orders）。 */
    private static String tailOf(String path, String module) {
        int idx = path.indexOf("/" + module);
        if (idx < 0) return "";
        String tail = path.substring(idx + module.length() + 1);
        return tail.endsWith("/") ? tail.substring(0, tail.length() - 1) : tail;
    }

    private static String clientIp(ServerHttpRequest req) {
        String xff = req.getHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.trim().isEmpty()) {
            int comma = xff.indexOf(',');
            return cut((comma > 0 ? xff.substring(0, comma) : xff).trim(), 64);
        }
        InetSocketAddress addr = req.getRemoteAddress();
        if (addr == null || addr.getAddress() == null) return "";
        return cut(addr.getAddress().isLoopbackAddress() ? "127.0.0.1" : addr.getAddress().getHostAddress(), 64);
    }

    private static long parseLong(String s) {
        if (s == null || s.trim().isEmpty()) return 0L;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE + 110; }
}
