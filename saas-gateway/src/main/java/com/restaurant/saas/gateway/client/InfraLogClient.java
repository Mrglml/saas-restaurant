package com.restaurant.saas.gateway.client;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.util.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.Map;

/** 网关异步上报操作日志到 saas-infra（失败只告警，不影响业务请求）。 */
@Component
public class InfraLogClient {
    private static final Logger log = LoggerFactory.getLogger(InfraLogClient.class);

    private final WebClient webClient;
    private final String internalToken;

    public InfraLogClient(@Value("${saas.infra.url:http://localhost:8103}") String infraUrl,
                          @Value("${saas.internal.token:${INTERNAL_TOKEN:saas-internal-demo-token}}") String internalToken) {
        this.webClient = WebClient.builder().baseUrl(infraUrl).build();
        this.internalToken = internalToken;
    }

    public void recordOperLog(Map<String, Object> payload) {
        webClient.post()
                .uri("/internal/infra/oper-logs")
                .header(HeaderNames.INTERNAL_TOKEN, internalToken)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(JsonUtil.toJson(payload))
                .retrieve()
                .toBodilessEntity()
                .timeout(Duration.ofSeconds(2))
                .subscribe(resp -> { }, err -> log.warn("record oper log failed: {}", err.getMessage()));
    }
}
