package com.restaurant.saas.auth.service;

import com.restaurant.saas.api.system.SystemAuthFeignClient;
import com.restaurant.saas.api.system.SystemUserAuthDTO;
import com.restaurant.saas.auth.dto.LoginRequest;
import com.restaurant.saas.auth.dto.LoginResponse;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.util.JwtUtil;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/** 登录：saas-system 内部接口取账号聚合 → BCrypt 校验 → 签发 JWT。 */
@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final SystemAuthFeignClient systemAuthClient;
    private final String jwtSecret;
    private final long accessExpireMinutes;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(SystemAuthFeignClient systemAuthClient,
                       @Value("${saas.jwt.secret}") String jwtSecret,
                       @Value("${saas.jwt.access-expire-minutes:30}") long accessExpireMinutes) {
        this.systemAuthClient = systemAuthClient;
        this.jwtSecret = jwtSecret;
        this.accessExpireMinutes = accessExpireMinutes;
    }

    public LoginResponse login(LoginRequest req) {
        SystemUserAuthDTO user;
        try {
            user = systemAuthClient.authUser(req.getTenantCode().trim(), req.getUsername().trim());
        } catch (FeignException e) {
            log.warn("login auth lookup failed tenantCode={} username={} status={}",
                    req.getTenantCode(), req.getUsername(), e.status());
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        if (user == null || !passwordEncoder.matches(req.getPassword(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号已停用");
        }

        UserContext ctx = new UserContext();
        ctx.setUserId(user.getUserId());
        ctx.setTenantId(user.getTenantId());
        ctx.setUsername(user.getUsername());
        ctx.setRoleCodes(user.getRoleCodes());
        ctx.setBrandId(user.getBrandId());
        ctx.setStoreIds(user.getStoreIds());
        ctx.setDataScope(user.getDataScope());

        String token = JwtUtil.createAccessToken(jwtSecret, accessExpireMinutes, ctx);
        try {
            systemAuthClient.touchLoginSuccess(user.getUserId());
        } catch (Exception e) {
            log.warn("touch login time failed userId={}", user.getUserId());
        }

        LoginResponse resp = new LoginResponse();
        resp.setAccessToken(token);
        resp.setExpiresIn(accessExpireMinutes * 60L);
        resp.setUserId(user.getUserId());
        resp.setTenantId(user.getTenantId());
        resp.setUsername(user.getUsername());
        resp.setDisplayName(user.getDisplayName());
        resp.setRoleCodes(user.getRoleCodes());
        resp.setDataScope(user.getDataScope());
        resp.setBrandId(user.getBrandId());
        resp.setStoreIds(user.getStoreIds());
        return resp;
    }
}
