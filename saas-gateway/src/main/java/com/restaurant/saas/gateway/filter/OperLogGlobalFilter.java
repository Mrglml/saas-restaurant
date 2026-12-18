package com.restaurant.saas.gateway.filter;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.gateway.client.InfraLogClient;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 操作日志：只记录经网关的写操作（POST/PUT/DELETE/PATCH），
 * 在鉴权过滤器之后执行（拿到 X-User-Id / X-Tenant-Id），响应结束后异步写入 saas-infra。
 * <p>字段级审计：读取写请求体生成<b>脱敏摘要</b>写入 {@code requestSummary}
 * （{@code METHOD uri | body: {...}}，口令/令牌/密钥/验证码整体打码、手机号保留前 3 后 4、证件/银行卡保留首 3 尾 2；
 * 超过 8KB 的请求体与二进制/文件流只记录大小不读原文），同时把请求体原样回放给下游，不影响业务。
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
        String prefix = method.name() + " " + uriOf(req);
        String contentType = req.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE);
        long contentLength = req.getHeaders().getContentLength();

        // 请求体过大：不读取原文，仅记录大小
        if (contentLength > OperLogBodyMasker.MAX_BODY_BYTES) {
            String summary = OperLogBodyMasker.tooLarge(prefix, contentLength);
            return chain.filter(exchange).doFinally(signal -> safeRecord(exchange, path, method, start, summary));
        }
        // 二进制/文件流：不读取原文，仅记录大小
        if (OperLogBodyMasker.looksBinary(contentType)) {
            String summary = OperLogBodyMasker.binary(prefix, contentLength);
            return chain.filter(exchange).doFinally(signal -> safeRecord(exchange, path, method, start, summary));
        }
        // 无请求体（DELETE、无 body 的写请求）：保持原有摘要格式
        if (contentLength == 0 || contentType == null && contentLength <= 0) {
            return chain.filter(exchange).doFinally(signal -> safeRecord(exchange, path, method, start, prefix));
        }

        // 读取请求体 → 生成脱敏摘要 → 包装成可重复订阅的请求体回放给下游
        return DataBufferUtils.join(req.getBody())
                .map(this::readBytes)
                .defaultIfEmpty(new byte[0])
                .onErrorResume(e -> Mono.just(new byte[0]))
                .flatMap(bytes -> {
                    // 无 content-length（chunked）时按实际字节数判定是否过大：只记大小不落原文
                    String summary = bytes.length > OperLogBodyMasker.MAX_BODY_BYTES
                            ? OperLogBodyMasker.tooLarge(prefix, bytes.length)
                            : OperLogBodyMasker.summarize(prefix, contentType,
                                    bytes.length == 0 ? null : new String(bytes, StandardCharsets.UTF_8), bytes.length);
                    ServerHttpRequestDecorator decorated = new ServerHttpRequestDecorator(req) {
                        @Override
                        public Flux<DataBuffer> getBody() {
                            if (bytes.length == 0) return Flux.empty();
                            return Flux.defer(() -> Flux.just(exchange.getResponse().bufferFactory().wrap(bytes)));
                        }
                    };
                    ServerWebExchange mutated = exchange.mutate().request(decorated).build();
                    return chain.filter(mutated)
                            .doFinally(signal -> safeRecord(mutated, path, method, start, summary));
                });
    }

    private byte[] readBytes(DataBuffer buf) {
        try {
            byte[] bytes = new byte[buf.readableByteCount()];
            buf.read(bytes);
            return bytes;
        } finally {
            DataBufferUtils.release(buf);
        }
    }

    private void safeRecord(ServerWebExchange exchange, String path, HttpMethod method, long start, String summary) {
        try {
            record(exchange, path, method, start, summary);
        } catch (Exception ignored) {
            // 日志埋点异常不影响业务响应
        }
    }

    private void record(ServerWebExchange exchange, String path, HttpMethod method, long start, String requestSummary) {
        ServerHttpRequest req = exchange.getRequest();
        ServerHttpResponse resp = exchange.getResponse();
        String uri = uriOf(req);
        String module = moduleOf(path);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", parseLong(req.getHeaders().getFirst(HeaderNames.TENANT_ID)));
        payload.put("userId", parseLong(req.getHeaders().getFirst(HeaderNames.USER_ID)));
        payload.put("module", module);
        payload.put("action", cut(method.name() + " /" + module + tailOf(path, module), 64));
        payload.put("method", method.name());
        payload.put("uri", uri);
        payload.put("requestSummary", requestSummary == null ? "" : OperLogBodyMasker.cut(requestSummary));
        HttpStatus status = resp.getStatusCode();
        payload.put("responseCode", status == null ? 0 : status.value());
        payload.put("costMs", (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - start));
        payload.put("traceId", req.getHeaders().getFirst(HeaderNames.TRACE_ID));
        payload.put("ip", clientIp(req));
        infraLogClient.recordOperLog(payload);
    }

    private static String uriOf(ServerHttpRequest req) {
        String path = req.getURI().getPath();
        String query = req.getURI().getRawQuery();
        return path + (query == null || query.isEmpty() ? "" : "?" + query);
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
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 110;
    }
}
