package com.restaurant.saas.trade.service;

import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class CustomerLoginCodes {
    private final JdbcTemplate db;
    private final RestTemplate http;
    private final boolean demo;
    private final String demoCode;
    private final String endpoint;
    private final String token;
    private final byte[] secret;
    private final SecureRandom random = new SecureRandom();

    public CustomerLoginCodes(JdbcTemplate db, RestTemplateBuilder builder,
                              @Value("${saas.c.demo-login-enabled:false}") boolean demo,
                              @Value("${saas.c.member-code:123456}") String demoCode,
                              @Value("${C_SMS_URL:}") String endpoint,
                              @Value("${C_SMS_TOKEN:}") String token,
                              @Value("${C_SMS_SECRET:}") String secret) {
        this.db = db;
        this.http = builder.setConnectTimeout(Duration.ofSeconds(2)).setReadTimeout(Duration.ofSeconds(5)).build();
        this.demo = demo;
        this.demoCode = demoCode;
        this.endpoint = endpoint;
        this.token = token;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public boolean demo() { return demo; }

    public boolean enabled() {
        return demo || (endpoint.startsWith("https://") && StringUtils.hasText(token) && secret.length >= 32);
    }

    private String mac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            StringBuilder hex = new StringBuilder();
            for (byte b : mac.doFinal(data.getBytes(StandardCharsets.UTF_8))) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public void send(CustomerSession session, String phone) {
        if (demo || !enabled()) throw new BizException(ErrorCode.FORBIDDEN, "短信登录未开启");
        Long tenant = session.getTenantId();
        String key = mac("member-login:" + tenant + ":" + phone);
        String nonce = UUID.randomUUID().toString();
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
        String digest = mac(key + ":" + nonce + ":" + code);
        // 同一手机号一分钟内只允许一条。并发请求只有写入当前 nonce 的一方可发送。
        db.update("INSERT INTO trade_login_code (tenant_id,phone_key,session_id,nonce,code_mac) VALUES (?,?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE nonce=IF(issued_at<=NOW()-INTERVAL 60 SECOND,VALUES(nonce),nonce), "
                + "session_id=IF(nonce=VALUES(nonce),VALUES(session_id),session_id), "
                + "code_mac=IF(nonce=VALUES(nonce),VALUES(code_mac),code_mac), "
                + "attempts=IF(nonce=VALUES(nonce),0,attempts), issued_at=IF(nonce=VALUES(nonce),NOW(),issued_at)",
                tenant, key, session.getGid(), nonce, digest);
        if (!nonce.equals(db.queryForObject("SELECT nonce FROM trade_login_code WHERE tenant_id=? AND phone_key=?",
                String.class, tenant, key))) throw new BizException(ErrorCode.RATE_LIMITED, "请稍后再获取验证码");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        Map<String, Object> body = new HashMap<>();
        body.put("phone", phone);
        body.put("code", code);
        body.put("tenantId", tenant);
        body.put("purpose", "MEMBER_LOGIN");
        body.put("expiresIn", 300);
        try {
            if (!http.postForEntity(endpoint, new HttpEntity<>(body, headers), Void.class).getStatusCode().is2xxSuccessful()) {
                throw new IllegalStateException();
            }
        } catch (RuntimeException ex) {
            db.update("UPDATE trade_login_code SET attempts=5 WHERE tenant_id=? AND phone_key=? AND nonce=?", tenant, key, nonce);
            throw new BizException(ErrorCode.SERVICE_BUSY, "短信发送失败，请稍后重试");
        }
    }

    public void verify(CustomerSession session, String phone, String code) {
        if (!enabled()) throw new BizException(ErrorCode.FORBIDDEN, "手机号登录未开启");
        if (demo) {
            if (StringUtils.hasText(code) && demoCode.equals(code.trim())) return;
        } else if (code != null && code.matches("[0-9]{6}")) {
            Long tenant = session.getTenantId();
            String key = mac("member-login:" + tenant + ":" + phone);
            String nonce = db.query("SELECT nonce FROM trade_login_code WHERE tenant_id=? AND phone_key=? AND session_id=?",
                    rs -> rs.next() ? rs.getString(1) : null, tenant, key, session.getGid());
            if (nonce != null) {
                String digest = mac(key + ":" + nonce + ":" + code);
                // 成功后立即失效，保留发送时间以限制重发。错误次数独立于入会事务。
                if (db.update("UPDATE trade_login_code SET attempts=5 WHERE tenant_id=? AND phone_key=? AND nonce=? "
                        + "AND code_mac=? AND attempts<5 AND issued_at>NOW()-INTERVAL 5 MINUTE",
                        tenant, key, nonce, digest) == 1) return;
                db.update("UPDATE trade_login_code SET attempts=attempts+1 WHERE tenant_id=? AND phone_key=? "
                        + "AND nonce=? AND attempts<5", tenant, key, nonce);
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "验证码错误");
    }

    @Scheduled(fixedDelay = 3600000)
    public void cleanExpired() {
        db.update("DELETE FROM trade_login_code WHERE issued_at < NOW() - INTERVAL 1 HOUR");
    }
}
