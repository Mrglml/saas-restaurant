package com.restaurant.saas.gateway.client;

import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.context.UserContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import java.time.Duration;

@Component
public class CurrentAccess {
    private final WebClient client;

    public CurrentAccess(@Value("${SAAS_SYSTEM_URL:http://localhost:8102}") String url,
                         @Value("${saas.internal.token:${INTERNAL_TOKEN:saas-internal-demo-token}}") String token) {
        client = WebClient.builder().baseUrl(url).defaultHeader(HeaderNames.INTERNAL_TOKEN,token).build();
    }

    public Mono<UserContext> load(UserContext identity) {
        return client.get().uri("/internal/system/users/current?tenantId={tenant}&userId={user}",
                        identity.getTenantId(),identity.getUserId())
                .retrieve().bodyToMono(UserContext.class).timeout(Duration.ofSeconds(3));
    }
}
