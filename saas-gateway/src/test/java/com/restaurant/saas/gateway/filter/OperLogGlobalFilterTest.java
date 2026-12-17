package com.restaurant.saas.gateway.filter;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.gateway.client.InfraLogClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 网关操作日志单测：断言只记录写请求、模块/动作/URI/状态码/耗时/追踪号/TraceId/IP 口径，
 * 以及白名单路径（登录、支付模拟回调、actuator、internal）与异常吞掉不影响响应。
 */
class OperLogGlobalFilterTest {

    private InfraLogClient infraLogClient;
    private OperLogGlobalFilter filter;

    @BeforeEach
    void setUp() {
        infraLogClient = mock(InfraLogClient.class);
        filter = new OperLogGlobalFilter(infraLogClient);
    }

    private GatewayFilterChain chain() {
        return exchange -> Mono.empty();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> capturePayload() {
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(infraLogClient).recordOperLog(captor.capture());
        return captor.getValue();
    }

    private ServerWebExchange exchange(MockServerHttpRequest request) {
        return MockServerWebExchange.from(request);
    }

    @Test
    @DisplayName("写请求记录完整审计负载：租户/用户/模块/动作/方法/URI/状态码/耗时/追踪号/IP")
    void writeRequestRecordsFullPayload() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/trade/orders/1001/pay?source=pos")
                .header(HeaderNames.TENANT_ID, "1")
                .header(HeaderNames.USER_ID, "1001")
                .header(HeaderNames.TRACE_ID, "trace-abc-123")
                .header("X-Forwarded-For", "203.0.113.9, 10.0.0.1")
                .remoteAddress(new InetSocketAddress("192.168.1.5", 5555))
                .build();
        MockServerWebExchange ex = MockServerWebExchange.from(request);
        ex.getResponse().setStatusCode(HttpStatus.OK);

        filter.filter(ex, chain()).block();

        Map<String, Object> p = capturePayload();
        assertThat(p.get("tenantId")).isEqualTo(1L);
        assertThat(p.get("userId")).isEqualTo(1001L);
        assertThat(p.get("module")).isEqualTo("trade");
        assertThat(p.get("action")).isEqualTo("POST /trade/orders/1001/pay");
        assertThat(p.get("method")).isEqualTo("POST");
        assertThat(p.get("uri")).isEqualTo("/api/trade/orders/1001/pay?source=pos");
        assertThat(p.get("requestSummary")).isEqualTo("POST /api/trade/orders/1001/pay?source=pos");
        assertThat(p.get("responseCode")).isEqualTo(200);
        assertThat((Integer) p.get("costMs")).isGreaterThanOrEqualTo(0);
        assertThat(p.get("traceId")).isEqualTo("trace-abc-123");
        assertThat(p.get("ip")).isEqualTo("203.0.113.9");
    }

    @Test
    @DisplayName("缺省上下文与回环地址：tenantId/userId 归 0、traceId 透传 null（infra 落库为空串）、IP 归一为 127.0.0.1")
    void defaultsForMissingHeadersAndLoopbackIp() {
        MockServerHttpRequest request = MockServerHttpRequest
                .put("/api/member/tags/100?force=true")
                .remoteAddress(new InetSocketAddress("127.0.0.1", 12345))
                .build();
        MockServerWebExchange ex = MockServerWebExchange.from(request);
        ex.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);

        filter.filter(ex, chain()).block();

        Map<String, Object> p = capturePayload();
        assertThat(p.get("tenantId")).isEqualTo(0L);
        assertThat(p.get("userId")).isEqualTo(0L);
        assertThat(p.get("module")).isEqualTo("member");
        assertThat(p.get("action")).isEqualTo("PUT /member/tags/100");
        assertThat(p.get("method")).isEqualTo("PUT");
        assertThat(p.get("uri")).isEqualTo("/api/member/tags/100?force=true");
        assertThat(p.get("responseCode")).isEqualTo(400);
        assertThat(p.get("traceId")).isNull();
        assertThat(p.get("ip")).isEqualTo("127.0.0.1");
    }

    @Test
    @DisplayName("响应未设置状态码时 responseCode 记 0")
    void nullResponseStatusRecordedAsZero() {
        MockServerHttpRequest request = MockServerHttpRequest.delete("/api/marketing/coupon-packs/9").build();

        filter.filter(exchange(request), chain()).block();

        Map<String, Object> p = capturePayload();
        assertThat(p.get("responseCode")).isEqualTo(0);
        assertThat(p.get("module")).isEqualTo("marketing");
        assertThat(p.get("action")).isEqualTo("DELETE /marketing/coupon-packs/9");
    }

    @Test
    @DisplayName("非 API 根路径：模块回退 gateway，动作 = 方法 + /gateway")
    void rootPathFallsBackToGatewayModule() {
        MockServerHttpRequest request = MockServerHttpRequest.post("/").build();

        filter.filter(exchange(request), chain()).block();

        Map<String, Object> p = capturePayload();
        assertThat(p.get("module")).isEqualTo("gateway");
        assertThat(p.get("action")).isEqualTo("POST /gateway");
        assertThat(p.get("uri")).isEqualTo("/");
    }

    @Test
    @DisplayName("超长路径动作与 IP 按列宽截断")
    void longActionAndIpAreTruncated() {
        StringBuilder uri = new StringBuilder("/api/trade/");
        for (int i = 0; i < 80; i++) uri.append('a');
        String longIp = "2001:0db8:85a3:0000:0000:8a2e:0370:7334:extra-segment-over-64-characters-long-value";
        MockServerHttpRequest request = MockServerHttpRequest
                .post(uri.toString())
                .header("X-Forwarded-For", longIp)
                .build();

        filter.filter(exchange(request), chain()).block();

        Map<String, Object> p = capturePayload();
        assertThat((String) p.get("action")).hasSize(64).startsWith("POST /trade/aaaa");
        assertThat((String) p.get("ip")).hasSize(64);
        assertThat((String) p.get("module")).isEqualTo("trade");
    }

    @Test
    @DisplayName("跳过不记录：GET/HEAD/OPTIONS 与登录、支付模拟回调、actuator、internal 路径")
    void skippedRequestsAreNotRecorded() {
        MockServerHttpRequest[] requests = {
                MockServerHttpRequest.get("/api/trade/orders").build(),
                MockServerHttpRequest.head("/api/trade/orders").build(),
                MockServerHttpRequest.options("/api/trade/orders").build(),
                MockServerHttpRequest.post("/api/auth/login").build(),
                MockServerHttpRequest.post("/api/pay/mock-notify/ali").build(),
                MockServerHttpRequest.post("/actuator/refresh").build(),
                MockServerHttpRequest.post("/internal/infra/oper-logs").build()
        };

        for (MockServerHttpRequest request : requests) {
            filter.filter(exchange(request), chain()).block();
        }

        verifyNoInteractions(infraLogClient);
    }

    @Test
    @DisplayName("日志上报异常被吞掉，不影响网关响应链路")
    void recordFailureDoesNotPropagate() {
        doThrow(new RuntimeException("infra down")).when(infraLogClient).recordOperLog(any());
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/trade/orders").build();

        assertThatCode(() -> filter.filter(exchange(request), chain()).block()).doesNotThrowAnyException();
        verify(infraLogClient).recordOperLog(any());
    }

    @Test
    @DisplayName("过滤器顺序在鉴权之后（HIGHEST_PRECEDENCE + 110）")
    void filterOrderIsAfterAuth() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 110);
    }
}
