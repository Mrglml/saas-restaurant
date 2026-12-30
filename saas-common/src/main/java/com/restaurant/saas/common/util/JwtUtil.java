package com.restaurant.saas.common.util;

import com.restaurant.saas.common.context.UserContext;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;

/** JWT 生成与解析（HS256，claim 与网关透传头一一对应）。 */
public final class JwtUtil {
    private JwtUtil() {}

    private static Key key(String secret) {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public static String createAccessToken(String secret, long expireMinutes, UserContext ctx) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(String.valueOf(ctx.getUserId()))
                .claim("tenantId", ctx.getTenantId())
                .claim("username", ctx.getUsername())
                .claim("roleCodes", ctx.getRoleCodes())
                .claim("brandId", ctx.getBrandId())
                .claim("storeIds", ctx.getStoreIds())
                .claim("tenantMode", ctx.getTenantMode())
                .claim("dataScope", ctx.getDataScope())
                .claim("permissions", ctx.getPermissions())
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expireMinutes * 60_000L))
                .signWith(key(secret), SignatureAlgorithm.HS256)
                .compact();
    }

    /** 解析失败或过期抛 io.jsonwebtoken.JwtException。 */
    public static UserContext parse(String secret, String token) {
        Claims claims = Jwts.parserBuilder().setSigningKey(key(secret)).build()
                .parseClaimsJws(token).getBody();
        UserContext ctx = new UserContext();
        ctx.setUserId(Long.valueOf(claims.getSubject()));
        ctx.setTenantId(toLong(claims.get("tenantId")));
        ctx.setUsername(claims.get("username", String.class));
        ctx.setRoleCodes(toStringList(claims.get("roleCodes")));
        ctx.setBrandId(toLong(claims.get("brandId")));
        ctx.setStoreIds(toLongList(claims.get("storeIds")));
        ctx.setTenantMode(claims.get("tenantMode", String.class));
        ctx.setDataScope(claims.get("dataScope", String.class));
        ctx.setPermissions(toStringList(claims.get("permissions")));
        return ctx;
    }

    private static Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).longValue();
        return Long.valueOf(String.valueOf(v));
    }

    private static List<String> toStringList(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof Collection) {
            for (Object o : (Collection<?>) v) out.add(String.valueOf(o));
        }
        return out;
    }

    private static List<Long> toLongList(Object v) {
        List<Long> out = new ArrayList<>();
        if (v instanceof Collection) {
            for (Object o : (Collection<?>) v) out.add(toLong(o));
        }
        return out;
    }
}
