package com.restaurant.saas.gateway.filter;

import com.restaurant.saas.common.constant.HeaderNames;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import com.restaurant.saas.common.context.TraceIdHolder;

/** 生成/透传 X-Trace-Id。 */
@Component
public class TraceIdGlobalFilter implements GlobalFilter, Ordered {
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        long start=System.nanoTime();
        String finalTraceId=TraceIdHolder.normalize(exchange.getRequest().getHeaders().getFirst(HeaderNames.TRACE_ID));
        ServerHttpRequest request = exchange.getRequest().mutate()
                .header(HeaderNames.TRACE_ID, finalTraceId).build();
        exchange.getResponse().getHeaders().set(HeaderNames.TRACE_ID, finalTraceId);
        return chain.filter(exchange.mutate().request(request).build()).doFinally(signal->{
            org.springframework.cloud.gateway.route.Route route=exchange.getAttribute(
                    org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
            org.slf4j.LoggerFactory.getLogger(TraceIdGlobalFilter.class).info(
                    "gateway trace={} route={} status={} elapsedMs={} signal={}",finalTraceId,
                    route==null?"unmatched":route.getId(),exchange.getResponse().getStatusCode(),
                    (System.nanoTime()-start)/1_000_000,signal);
        });
    }

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }
}
