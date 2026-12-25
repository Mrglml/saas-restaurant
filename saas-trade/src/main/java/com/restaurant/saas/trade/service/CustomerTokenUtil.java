package com.restaurant.saas.trade.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.MessageDigest;
import java.util.Date;

/**
 * C 端扫码会话令牌（与后台管理端 JWT 隔离）：
 * 使用由 saas.jwt.secret 派生出的独立密钥签名 + typ=C 标记，网关后台鉴权解析必然失败，
 * 后台令牌同样无法通过此处解析，双向不可混用。
 */
public final class CustomerTokenUtil {
    private static final String TYPE = "C";

    private CustomerTokenUtil() {}

    private static Key key(String secret) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((secret + ":c-end-session").getBytes(StandardCharsets.UTF_8));
            return Keys.hmacShaKeyFor(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String create(String secret, long ttlSeconds, CustomerSession s) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(s.getGid())
                .setId(s.getGid())
                .claim("typ", TYPE)
                .claim("tenantId", s.getTenantId())
                .claim("storeId", s.getStoreId())
                .claim("tableId", s.getTableId())
                .claim("tableNo", s.getTableNo())
                .claim("qr", s.getQrToken())
                .claim("memberId", s.getMemberId() == null ? 0L : s.getMemberId())
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + ttlSeconds * 1000L))
                .signWith(key(secret), SignatureAlgorithm.HS256)
                .compact();
    }

    /** 解析失败或过期抛 io.jsonwebtoken.JwtException。 */
    public static CustomerSession parse(String secret, String token) {
        Claims c = Jwts.parserBuilder().setSigningKey(key(secret)).build()
                .parseClaimsJws(token).getBody();
        if (!TYPE.equals(c.get("typ", String.class))) {
            throw new JwtException("not customer token");
        }
        Long tenantId = toLong(c.get("tenantId"));
        Long storeId = toLong(c.get("storeId"));
        Long tableId = toLong(c.get("tableId"));
        String tableNo = c.get("tableNo", String.class);
        String qr = c.get("qr", String.class);
        if (tenantId == null || storeId == null || tableId == null || tableNo == null || qr == null) {
            throw new JwtException("invalid customer token claims");
        }
        CustomerSession s = new CustomerSession();
        s.setTenantId(tenantId);
        s.setStoreId(storeId);
        s.setTableId(tableId);
        s.setTableNo(tableNo);
        s.setQrToken(qr);
        s.setMemberId(toLong(c.get("memberId")) == null ? 0L : toLong(c.get("memberId")));
        s.setGid(c.getId() == null ? c.getSubject() : c.getId());
        return s;
    }

    private static Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).longValue();
        return Long.valueOf(String.valueOf(v));
    }
}
