package com.restaurant.saas.gateway.filter;

import com.restaurant.saas.gateway.client.CurrentAccess;
import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.util.JwtUtil;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;

/** 网关鉴权：校验 JWT 后透传 X-Permissions，并剥离客户端伪造的身份头与权限头。 */
class AuthGlobalFilterTest {
    @Test
    void subscriptionRestrictionsOverrideWildcard() {
        UserContext current=JwtUtil.parse(SECRET,token());
        current.setPermissions(Arrays.asList("*","billing:no-ai","billing:no-finance"));
        org.mockito.Mockito.doReturn(Mono.just(current)).when(access).load(org.mockito.Mockito.any());
        for(String path:Arrays.asList("/api/insight/ai/center","/api/trade/finance","/api/pay/finance/shifts/101","/api/trade;v=2/finance")){
            MockServerWebExchange req=MockServerWebExchange.from(MockServerHttpRequest.get(path)
                    .header(HeaderNames.AUTHORIZATION,"Bearer "+token()).build());
            filter.filter(req,ignored->{throw new AssertionError("unexpected forward");}).block();
            assertThat(req.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        ServerWebExchange[] output=new ServerWebExchange[1];
        captured(MockServerHttpRequest.get("/api/trade/orders").header(HeaderNames.AUTHORIZATION,"Bearer "+token()).build(),output);
        assertThat(output[0]).isNotNull();
    }

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private final CurrentAccess access = org.mockito.Mockito.mock(CurrentAccess.class);
    private final AuthGlobalFilter filter = new AuthGlobalFilter(SECRET,access);
    {
        org.mockito.Mockito.when(access.load(org.mockito.Mockito.any())).thenAnswer(invocation ->
                Mono.just((UserContext) invocation.getArgument(0)));
    }

    private String token() {
        UserContext ctx = new UserContext();
        ctx.setUserId(3L);
        ctx.setTenantId(1L);
        ctx.setUsername("store_mgr_101");
        ctx.setRoleCodes(Arrays.asList("STORE_MANAGER"));
        ctx.setBrandId(0L);
        ctx.setStoreIds(Arrays.asList(101L));
        ctx.setDataScope("STORE");
        ctx.setPermissions(Arrays.asList("member:member:list", "trade:order:list", "member:member:list"));
        return JwtUtil.createAccessToken(SECRET, 30, ctx);
    }

    private void captured(MockServerHttpRequest request, ServerWebExchange[] holder) {
        GatewayFilterChain chain = exchange -> {
            holder[0] = exchange;
            return Mono.empty();
        };
        filter.filter(MockServerWebExchange.from(request), chain).block();
    }

    @Test
    @DisplayName("合法 JWT：按 claim 注入 X-Permissions，并覆盖客户端伪造的权限头/身份头")
    void injectsPermissionsAndStripsForgedHeaders() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/member/members")
                .header(HeaderNames.AUTHORIZATION, "Bearer " + token())
                .header(HeaderNames.PERMISSIONS, "*")
                .header(HeaderNames.ROLE_CODES, "CHAIN_ADMIN")
                .header(HeaderNames.TENANT_ID, "999")
                .build();
        ServerWebExchange[] holder = new ServerWebExchange[1];
        captured(request, holder);

        assertThat(holder[0]).isNotNull();
        org.springframework.http.HttpHeaders h = holder[0].getRequest().getHeaders();
        assertThat(h.getFirst(HeaderNames.PERMISSIONS)).isEqualTo("member:member:list,trade:order:list,member:member:list");
        assertThat(h.getFirst(HeaderNames.ROLE_CODES)).isEqualTo("STORE_MANAGER");
        assertThat(h.getFirst(HeaderNames.TENANT_ID)).isEqualTo("1");
        assertThat(h.getFirst(HeaderNames.USER_ID)).isEqualTo("3");
        assertThat(h.getFirst(HeaderNames.DATA_SCOPE)).isEqualTo("STORE");
    }

    @Test
    @DisplayName("白名单登录与 actuator：剥离外部伪造的 X-Permissions，不透传任何身份头")
    void whitelistStripsPermissionsHeader() {
        for (String path : new String[]{"/api/auth/login", "/actuator/health"}) {
            MockServerHttpRequest request = MockServerHttpRequest.post(path)
                    .header(HeaderNames.PERMISSIONS, "*")
                    .header(HeaderNames.ROLE_CODES, "CHAIN_ADMIN")
                    .build();
            ServerWebExchange[] holder = new ServerWebExchange[1];
            captured(request, holder);
            assertThat(holder[0]).isNotNull();
            assertThat(holder[0].getRequest().getHeaders().containsKey(HeaderNames.PERMISSIONS)).isFalse();
            assertThat(holder[0].getRequest().getHeaders().containsKey(HeaderNames.ROLE_CODES)).isFalse();
        }
    }

    @Test
    @DisplayName("C 端 /api/c/** 无需后台 JWT 直接放行，并剥离伪造的身份头/权限头/内部令牌头")
    void cEndpointsPassThroughWithoutAdminJwtAndStripIdentityHeaders() {
        for (String path : new String[]{"/api/c/scan", "/api/c/menu", "/api/c/orders/NO123/pay"}) {
            MockServerHttpRequest request = MockServerHttpRequest.post(path)
                    .header(HeaderNames.PERMISSIONS, "*")
                    .header(HeaderNames.ROLE_CODES, "CHAIN_ADMIN")
                    .header(HeaderNames.USER_ID, "1")
                    .header(HeaderNames.TENANT_ID, "1")
                    .header(HeaderNames.DATA_SCOPE, "ALL")
                    .header(HeaderNames.STORE_IDS, "101")
                    .header(HeaderNames.INTERNAL_TOKEN, "forged-internal")
                    .build();
            ServerWebExchange[] holder = new ServerWebExchange[1];
            captured(request, holder);
            assertThat(holder[0]).isNotNull();
            org.springframework.http.HttpHeaders h = holder[0].getRequest().getHeaders();
            for (String name : new String[]{HeaderNames.PERMISSIONS, HeaderNames.ROLE_CODES, HeaderNames.USER_ID,
                    HeaderNames.TENANT_ID, HeaderNames.DATA_SCOPE, HeaderNames.STORE_IDS, HeaderNames.INTERNAL_TOKEN}) {
                assertThat(h.containsKey(name)).as("header %s should be stripped", name).isFalse();
            }
        }
    }

    @Test
    @DisplayName("无令牌 401、伪造令牌 401、/internal/** 403 且不进入下游")
    void rejectsInvalidRequests() {
        ServerWebExchange[] holder = new ServerWebExchange[1];
        GatewayFilterChain chain = exchange -> {
            holder[0] = exchange;
            return Mono.empty();
        };

        MockServerWebExchange noToken = MockServerWebExchange.from(MockServerHttpRequest.get("/api/member/members").build());
        filter.filter(noToken, chain).block();
        assertThat(noToken.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(holder[0]).isNull();

        MockServerWebExchange badToken = MockServerWebExchange.from(MockServerHttpRequest.get("/api/member/members")
                .header(HeaderNames.AUTHORIZATION, "Bearer not-a-jwt").build());
        filter.filter(badToken, chain).block();
        assertThat(badToken.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(holder[0]).isNull();

        MockServerWebExchange internal = MockServerWebExchange.from(MockServerHttpRequest.get("/internal/org/stores/101").build());
        filter.filter(internal, chain).block();
        assertThat(internal.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(holder[0]).isNull();
    }

    @Test
    void liveAccessReplacesLoginSnapshot() {
        UserContext current = JwtUtil.parse(SECRET,token());
        current.setPermissions(Arrays.asList("org:store:list"));
        current.setStoreIds(Arrays.asList(102L));
        org.mockito.Mockito.doReturn(Mono.just(current)).when(access).load(org.mockito.Mockito.any());
        ServerWebExchange[] output = new ServerWebExchange[1];
        captured(MockServerHttpRequest.get("/api/org/stores")
                .header(HeaderNames.AUTHORIZATION,"Bearer " + token()).build(),output);
        assertThat(output[0].getRequest().getHeaders().getFirst(HeaderNames.PERMISSIONS)).isEqualTo("org:store:list");
        assertThat(output[0].getRequest().getHeaders().getFirst(HeaderNames.STORE_IDS)).isEqualTo("102");
    }

    @Test
    void unavailableAccessServiceDoesNotUseStalePermissions() {
        org.mockito.Mockito.doReturn(Mono.error(new IllegalStateException("offline"))).when(access).load(org.mockito.Mockito.any());
        MockServerWebExchange request = MockServerWebExchange.from(MockServerHttpRequest.get("/api/system/users")
                .header(HeaderNames.AUTHORIZATION,"Bearer " + token()).build());
        filter.filter(request, ignored -> { throw new AssertionError("unexpected forward"); }).block();
        assertThat(request.getResponse().getStatusCode().value()).isEqualTo(
                com.restaurant.saas.common.result.ErrorCode.SERVICE_BUSY.getHttpStatus());
    }
}
