package com.restaurant.saas.gateway.filter;

import com.restaurant.saas.gateway.client.CurrentAccess;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.context.TraceIdHolder;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.common.util.JwtUtil;
import io.jsonwebtoken.ExpiredJwtException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 网关鉴权：校验 JWT，剥离客户端伪造的身份头，再按 claim 注入 X-User-* 透传给下游。
 * 白名单：仅登录与 actuator；/internal/** 一律不放行；mock-notify 需登录（已移出白名单）。
 */
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {
    private static final Set<String> WHITE_LIST = new HashSet<>(Arrays.asList(
            "/api/auth/login"
    ));

    private final String jwtSecret;
    private final CurrentAccess access;

    public AuthGlobalFilter(@Value("${saas.jwt.secret}") String jwtSecret, CurrentAccess access) {
        this.access = access;
        this.jwtSecret = jwtSecret;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();

        if (path.startsWith("/internal/")) {
            return reject(exchange, ErrorCode.FORBIDDEN);
        }
        // C 端扫码点餐：网关不做后台 JWT 鉴权，仅剥离伪造身份头放行；由 saas-trade 按 C 会话令牌（独立密钥）自行校验
        if (path.startsWith("/api/c/")) {
            return chain.filter(stripIdentityHeaders(exchange));
        }
        if (path.startsWith("/actuator") || WHITE_LIST.contains(path)) {
            return chain.filter(stripIdentityHeaders(exchange));
        }

        String auth = request.getHeaders().getFirst(HeaderNames.AUTHORIZATION);
        if (auth == null || !auth.startsWith(HeaderNames.BEARER_PREFIX)) {
            return reject(exchange, ErrorCode.UNAUTHORIZED, "未登录或缺少凭证");
        }
        UserContext ctx;
        try {
            ctx = JwtUtil.parse(jwtSecret, auth.substring(HeaderNames.BEARER_PREFIX.length()));
        } catch (ExpiredJwtException e) {
            return reject(exchange, ErrorCode.TOKEN_EXPIRED, "登录已过期");
        } catch (Exception e) {
            return reject(exchange, ErrorCode.UNAUTHORIZED, "凭证无效");
        }

        return access.load(ctx)
                .map(java.util.Optional::of)
                .defaultIfEmpty(java.util.Optional.empty())
                .onErrorResume(e -> {
                    if (e instanceof WebClientResponseException) {
                        int code = ((WebClientResponseException)e).getRawStatusCode();
                        if (code == 401 || code == 403) return Mono.just(java.util.Optional.of(new UserContext()));
                    }
                    return Mono.just(java.util.Optional.empty());
                })
                .flatMap(result -> {
                    if (!result.isPresent()) return reject(exchange, ErrorCode.SERVICE_BUSY);
                    UserContext current = result.get();
                    if (!ctx.getTenantId().equals(current.getTenantId()) || !ctx.getUserId().equals(current.getUserId())
                            || current.getRoleCodes().isEmpty()) {
                        return reject(exchange, ErrorCode.UNAUTHORIZED, "账号权限已失效");
                    }
                    java.util.List<String> rights = current.getPermissions();
                    String route = path.replaceAll(";[^/]*","").replaceAll("/+","/");
                    if (rights.contains("billing:operator") && !route.equals("/api/auth/me")
                            && !route.equals("/api/auth/logout") && !route.equals("/api/system/billing")
                            && !route.startsWith("/api/system/billing/")) {
                        return reject(exchange, ErrorCode.FORBIDDEN);
                    }
                    if ((rights.contains("billing:no-ai") && route.startsWith("/api/insight/ai"))
                            || (rights.contains("billing:no-finance") && (route.startsWith("/api/trade/finance")
                            || route.startsWith("/api/pay/finance")))) {
                        return reject(exchange, ErrorCode.FORBIDDEN, "当前订阅未包含此模块，请联系商户负责人");
                    }
                    return forward(exchange,chain,current);
                });
    }

    private Mono<Void> forward(ServerWebExchange exchange, GatewayFilterChain chain, UserContext ctx) {
        ServerHttpRequest mutated = exchange.getRequest().mutate().headers(h -> {
            removeIdentityHeaders(h);
            h.set(HeaderNames.USER_ID, String.valueOf(ctx.getUserId()));
            h.set(HeaderNames.TENANT_ID, String.valueOf(ctx.getTenantId()));
            if (ctx.getUsername() != null) h.set(HeaderNames.USERNAME, ctx.getUsername());
            h.set(HeaderNames.ROLE_CODES, String.join(",", ctx.getRoleCodes()));
            if (ctx.getBrandId() != null) h.set(HeaderNames.BRAND_ID, String.valueOf(ctx.getBrandId()));
            h.set(HeaderNames.STORE_IDS, joinLongs(ctx.getStoreIds()));
            if (ctx.getTenantMode() != null) h.set(HeaderNames.TENANT_MODE, ctx.getTenantMode());
            if (ctx.getDataScope() != null) h.set(HeaderNames.DATA_SCOPE, ctx.getDataScope());
            h.set(HeaderNames.PERMISSIONS, String.join(",", ctx.getPermissions()));
        }).build();
        return chain.filter(exchange.mutate().request(mutated).build());
    }

    private ServerWebExchange stripIdentityHeaders(ServerWebExchange exchange) {
        ServerHttpRequest req = exchange.getRequest().mutate()
                .headers(this::removeIdentityHeaders).build();
        return exchange.mutate().request(req).build();
    }

    private void removeIdentityHeaders(org.springframework.http.HttpHeaders h) {
        h.remove(HeaderNames.USER_ID);
        h.remove(HeaderNames.TENANT_ID);
        h.remove(HeaderNames.USERNAME);
        h.remove(HeaderNames.ROLE_CODES);
        h.remove(HeaderNames.BRAND_ID);
        h.remove(HeaderNames.STORE_IDS);
        h.remove(HeaderNames.TENANT_MODE);
        h.remove(HeaderNames.DATA_SCOPE);
        // 外部请求一律剥离权限点：仅由网关按 JWT claim 重新注入
        h.remove(HeaderNames.PERMISSIONS);
        // 外部请求一律剥离内部令牌：仅服务间 Feign/网关内部调用可使用 X-Internal-Token
        h.remove(HeaderNames.INTERNAL_TOKEN);
    }

    private String joinLongs(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(ids.get(i));
        }
        return sb.toString();
    }

    private Mono<Void> reject(ServerWebExchange exchange, ErrorCode ec) {
        return reject(exchange, ec, ec.getMsg());
    }

    private Mono<Void> reject(ServerWebExchange exchange, ErrorCode ec, String msg) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.valueOf(ec.getHttpStatus()));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String traceId = exchange.getRequest().getHeaders().getFirst(HeaderNames.TRACE_ID);
        TraceIdHolder.set(traceId);
        byte[] body;
        try {
            body = JsonUtil.toJson(R.fail(ec.getCode(), msg)).getBytes(StandardCharsets.UTF_8);
        } finally {
            TraceIdHolder.clear();
        }
        DataBuffer buffer = response.bufferFactory().wrap(body);
        return response.writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE + 100; }
}
