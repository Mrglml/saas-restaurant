package com.restaurant.saas.trade.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.util.JwtUtil;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * C 端会话令牌：独立派生密钥（secret + ":c-end-session"）+ typ=C，
 * 与后台 JWT 双向不可混用，篡改/缺 claim 一律拒绝。
 */
class CustomerTokenUtilTest {

    private static final String SECRET = "saas-dev-only-jwt-secret-change-me-0123456789";

    private static CustomerSession session(long memberId) {
        CustomerSession s = new CustomerSession();
        s.setTenantId(1L);
        s.setStoreId(101L);
        s.setTableId(9L);
        s.setTableNo("A01");
        s.setQrToken("qr-token-abc");
        s.setMemberId(memberId);
        s.setGid("gid-1");
        return s;
    }

    @Test
    @DisplayName("签发与解析：租户/门店/桌台/二维码版本/会员 claim 完整还原")
    void createAndParseRoundTrip() {
        String token = CustomerTokenUtil.create(SECRET, 3600, session(0L));
        CustomerSession parsed = CustomerTokenUtil.parse(SECRET, token);
        assertThat(parsed.getTenantId()).isEqualTo(1L);
        assertThat(parsed.getStoreId()).isEqualTo(101L);
        assertThat(parsed.getTableId()).isEqualTo(9L);
        assertThat(parsed.getTableNo()).isEqualTo("A01");
        assertThat(parsed.getQrToken()).isEqualTo("qr-token-abc");
        assertThat(parsed.getMemberId()).isZero();
        assertThat(parsed.getGid()).isEqualTo("gid-1");

        CustomerSession memberSession = CustomerTokenUtil.parse(SECRET,
                CustomerTokenUtil.create(SECRET, 3600, session(2001L)));
        assertThat(memberSession.getMemberId()).isEqualTo(2001L);
    }

    @Test
    @DisplayName("与后台 JWT 双向隔离：后台 JWT 不能当 C 会话，C 会话也不能通过后台 JwtUtil 校验；换密钥/篡改即拒绝")
    void isolatedFromAdminJwt() {
        UserContext ctx = new UserContext();
        ctx.setUserId(1L);
        ctx.setTenantId(1L);
        ctx.setUsername("admin");
        ctx.setRoleCodes(Collections.singletonList("CHAIN_ADMIN"));
        ctx.setDataScope("ALL");
        String adminJwt = JwtUtil.createAccessToken(SECRET, 30, ctx);

        assertThat(catchThrowableOfType(() -> CustomerTokenUtil.parse(SECRET, adminJwt), JwtException.class))
                .isInstanceOf(JwtException.class);

        String cToken = CustomerTokenUtil.create(SECRET, 3600, session(0L));
        assertThat(catchThrowableOfType(() -> JwtUtil.parse(SECRET, cToken), Exception.class))
                .isInstanceOf(Exception.class);
        assertThat(catchThrowableOfType(() -> CustomerTokenUtil.parse("another-secret", cToken), JwtException.class))
                .isInstanceOf(JwtException.class);

        String tampered = cToken.substring(0, cToken.length() - 2) + (cToken.endsWith("aa") ? "bb" : "aa");
        assertThat(catchThrowableOfType(() -> CustomerTokenUtil.parse(SECRET, tampered), JwtException.class))
                .isInstanceOf(JwtException.class);
        assertThat(catchThrowableOfType(() -> CustomerTokenUtil.parse(SECRET, "not-a-jwt"), JwtException.class))
                .isInstanceOf(JwtException.class);
        assertThat(catchThrowableOfType(() -> CustomerTokenUtil.parse(SECRET, " "), RuntimeException.class))
                .isInstanceOf(RuntimeException.class);
    }
}
