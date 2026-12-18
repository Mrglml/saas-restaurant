package com.restaurant.saas.gateway.filter;

import com.restaurant.saas.gateway.client.InfraLogClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 操作日志字段级审计（请求体脱敏摘要）：
 * 断言 JSON 递归脱敏（口令/令牌/密钥/签名/手机号/证件/银行卡）、表单脱敏、非法 JSON 与纯文本不泄露原文、
 * 二进制与超大请求体不读原文只记大小、摘要截断到 1024，以及请求体原样回放给下游。
 */
class OperLogBodyAuditTest {

    private InfraLogClient infraLogClient;
    private OperLogGlobalFilter filter;

    @BeforeEach
    void setUp() {
        infraLogClient = mock(InfraLogClient.class);
        filter = new OperLogGlobalFilter(infraLogClient);
    }

    private GatewayFilterChain capturing(AtomicReference<String> captured) {
        return ex -> DataBufferUtils.join(ex.getRequest().getBody())
                .map(buf -> {
                    byte[] b = new byte[buf.readableByteCount()];
                    buf.read(b);
                    DataBufferUtils.release(buf);
                    return new String(b, StandardCharsets.UTF_8);
                })
                .defaultIfEmpty("")
                .doOnNext(captured::set)
                .then();
    }

    @SuppressWarnings("unchecked")
    private String summaryOf(MockServerHttpRequest request, AtomicReference<String> captured) {
        MockServerWebExchange ex = MockServerWebExchange.from(request);
        ex.getResponse().setStatusCode(HttpStatus.OK);
        filter.filter(ex, capturing(captured)).block();
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(infraLogClient).recordOperLog(captor.capture());
        Object s = captor.getValue().get("requestSummary");
        return s == null ? "" : s.toString();
    }

    @Test
    @DisplayName("JSON 请求体记录脱敏摘要并原样回放给下游：password 打码、手机号保留前 3 后 4、其他字段保留")
    void jsonBodyIsMaskedAndReplayed() {
        String body = "{\"username\":\"alice\",\"password\":\"Secr3t!\",\"phone\":\"13800138000\",\"roleIds\":[1,2]}";
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/system/users")
                .contentType(MediaType.APPLICATION_JSON).body(body);
        AtomicReference<String> captured = new AtomicReference<>();

        String summary = summaryOf(request, captured);

        assertThat(summary).startsWith("POST /api/system/users | body: {");
        assertThat(summary).contains("\"username\":\"alice\"");
        assertThat(summary).contains("\"password\":\"***\"");
        assertThat(summary).contains("\"phone\":\"138****8000\"");
        assertThat(summary).contains("\"roleIds\":[1,2]");
        assertThat(summary).doesNotContain("Secr3t").doesNotContain("13800138000");
        assertThat(captured.get()).isEqualTo(body);
    }

    @Test
    @DisplayName("嵌套对象与数组递归脱敏：令牌/密钥/签名/旧密码/验证码/证件/银行卡/嵌套手机号")
    void nestedSensitiveFieldsAreMasked() {
        String body = "{\"auth\":{\"accessToken\":\"aaa.bbb.ccc\",\"refreshToken\":\"rrr\"},"
                + "\"secret\":\"s3\",\"sign\":\"sig123\",\"oldPwd\":\"old\",\"verifyCode\":\"8888\","
                + "\"idCard\":\"330106199001011234\",\"bankCard\":\"6222021234567890123\","
                + "\"nested\":{\"list\":[{\"mobile\":\"13912345678\"},{\"mobile\":\"13800138000\"}]}}";
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/member/members")
                .contentType(MediaType.APPLICATION_JSON).body(body);

        String summary = summaryOf(request, new AtomicReference<>());

        assertThat(summary).contains("\"accessToken\":\"***\"");
        assertThat(summary).contains("\"refreshToken\":\"***\"");
        assertThat(summary).contains("\"secret\":\"***\"");
        assertThat(summary).contains("\"sign\":\"***\"");
        assertThat(summary).contains("\"oldPwd\":\"***\"");
        assertThat(summary).contains("\"verifyCode\":\"***\"");
        assertThat(summary).contains("\"idCard\":\"330******34\"");
        assertThat(summary).contains("\"bankCard\":\"***\"");
        assertThat(summary).contains("\"mobile\":\"139****5678\"");
        assertThat(summary).contains("\"mobile\":\"138****8000\"");
        assertThat(summary).doesNotContain("aaa.bbb.ccc").doesNotContain("sig123")
                .doesNotContain("330106199001011234").doesNotContain("13912345678")
                .doesNotContain("6222021234567890123");
    }

    @Test
    @DisplayName("超长字符串截断到 100 字符、数组超过 10 项截断并标注总项数")
    void longStringAndLargeArrayAreTruncated() {
        StringBuilder sb = new StringBuilder("{\"remark\":\"");
        for (int i = 0; i < 150; i++) sb.append('x');
        sb.append("\",\"ids\":[");
        for (int i = 0; i < 15; i++) {
            if (i > 0) sb.append(',');
            sb.append(i + 1);
        }
        sb.append("]}");
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/trade/orders")
                .contentType(MediaType.APPLICATION_JSON).body(sb.toString());

        String summary = summaryOf(request, new AtomicReference<>());

        assertThat(summary).contains("\"remark\":\"" + repeat('x', 100) + "...\"");
        assertThat(summary).doesNotContain(repeat('x', 101));
        assertThat(summary).contains("10,\"...(共15项)\"");
        assertThat(summary).contains("\"ids\":[1,2,3,4,5,6,7,8,9,10,");
    }

    @Test
    @DisplayName("null/布尔/数字/普通字符串原样保留")
    void nonSensitiveScalarsAreKept() {
        String body = "{\"enabled\":true,\"count\":3,\"remark\":null,\"url\":\"/x\",\"status\":\"OPEN\"}";
        MockServerHttpRequest request = MockServerHttpRequest.put("/api/marketing/activities/5")
                .contentType(MediaType.APPLICATION_JSON).body(body);

        String summary = summaryOf(request, new AtomicReference<>());

        assertThat(summary).contains("\"enabled\":true,\"count\":3,\"remark\":null,\"url\":\"/x\",\"status\":\"OPEN\"");
    }

    @Test
    @DisplayName("非法 JSON 不泄露原文只记录字节数，且原文仍完整传给下游")
    void malformedJsonIsNotLeaked() {
        String body = "{\"password\":\"leakme\"";
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/system/users")
                .contentType(MediaType.APPLICATION_JSON).body(body);
        AtomicReference<String> captured = new AtomicReference<>();

        String summary = summaryOf(request, captured);

        assertThat(summary).isEqualTo("POST /api/system/users | body: [非法JSON请求体 20B]");
        assertThat(summary).doesNotContain("leakme");
        assertThat(captured.get()).isEqualTo(body);
    }

    @Test
    @DisplayName("纯文本请求体不记录原文，只记录字节数")
    void plainTextBodyOnlyRecordsSize() {
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/infra/anything")
                .contentType(MediaType.TEXT_PLAIN).body("hello world");

        String summary = summaryOf(request, new AtomicReference<>());

        assertThat(summary).isEqualTo("POST /api/infra/anything | body: [文本请求体 11B]");
        assertThat(summary).doesNotContain("hello");
    }

    @Test
    @DisplayName("表单请求体按字段名脱敏：password/oldPwd 打码、phone 脱敏、其他键保留")
    void formBodyIsMasked() {
        String body = "username=bob&password=p%40ss&phone=13800138000&oldPwd=x";
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/auth/anything")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(body);

        String summary = summaryOf(request, new AtomicReference<>());

        assertThat(summary).isEqualTo("POST /api/auth/anything | body: username=bob&password=***&phone=138****8000&oldPwd=***");
    }

    @Test
    @DisplayName("二进制请求体不读原文只记大小，下游仍拿到原始字节")
    void binaryBodyIsNotReadAndStillForwarded() {
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/product/upload")
                .contentType(MediaType.IMAGE_PNG).header("Content-Length", "7").body("PNGDATA");
        AtomicReference<String> captured = new AtomicReference<>();

        String summary = summaryOf(request, captured);

        assertThat(summary).isEqualTo("POST /api/product/upload | body: [二进制请求体 7B]");
        assertThat(captured.get()).isEqualTo("PNGDATA");
    }

    @Test
    @DisplayName("content-length 超过 8KB 不读取请求体，只记大小，下游仍拿到完整请求体")
    void oversizedBodyIsSkippedAndStillForwarded() {
        String big = repeat('x', 9000);
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/marketing/anything")
                .contentType(MediaType.TEXT_PLAIN).body(big);  // Mock 未带 Content-Length，走实际字节数兜底
        AtomicReference<String> captured = new AtomicReference<>();

        String summary = summaryOf(request, captured);

        assertThat(summary).isEqualTo("POST /api/marketing/anything | body: [过大 9000B]");
        assertThat(captured.get()).isEqualTo(big);
    }

    @Test
    @DisplayName("摘要总长超过 1024 截断并以 ... 结尾，下游请求体不受影响")
    void summaryIsCappedAtColumnWidth() {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < 60; i++) {
            if (i > 0) sb.append(',');
            sb.append("\"field").append(i).append("\":\"value-").append(i).append("-").append(repeat('y', 10)).append("\"");
        }
        sb.append('}');
        String body = sb.toString();
        MockServerHttpRequest request = MockServerHttpRequest.post("/api/trade/orders")
                .contentType(MediaType.APPLICATION_JSON).body(body);
        AtomicReference<String> captured = new AtomicReference<>();

        String summary = summaryOf(request, captured);

        assertThat(summary).hasSize(1024);
        assertThat(summary).endsWith("...");
        assertThat(summary).startsWith("POST /api/trade/orders | body: {");
        assertThat(captured.get()).isEqualTo(body);
    }

    @Test
    @DisplayName("无请求体（DELETE / 空 JSON）摘要保持 METHOD uri 原格式，不带 body 段")
    void emptyBodyKeepsLegacyFormat() {
        MockServerHttpRequest delete = MockServerHttpRequest.delete("/api/marketing/coupon-packs/9").build();
        assertThat(summaryOf(delete, new AtomicReference<>()))
                .isEqualTo("DELETE /api/marketing/coupon-packs/9");
    }

    @Test
    @DisplayName("脱敏规则边界：非 11 位号码回退前 2 后 2、过短整体打码、18 位末位 X 证件号、非标准卡号整体打码")
    void maskerFallbacks() {
        assertThat(OperLogBodyMasker.maskPhone("0571-88888888")).isEqualTo("05****88");
        assertThat(OperLogBodyMasker.maskPhone("123")).isEqualTo("***");
        assertThat(OperLogBodyMasker.maskPhone(null)).isEqualTo("***");
        assertThat(OperLogBodyMasker.maskId("33010619900101123X")).isEqualTo("330******3X");
        assertThat(OperLogBodyMasker.maskId("12345")).isEqualTo("***");
        assertThat(OperLogBodyMasker.maskId(null)).isEqualTo("***");
        assertThat(OperLogBodyMasker.summarize("POST /api/x", "application/json", "", 0)).isEqualTo("POST /api/x");
        assertThat(OperLogBodyMasker.summarize("POST /api/x", "application/json", null, 0)).isEqualTo("POST /api/x");
    }

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(c);
        return sb.toString();
    }
}
