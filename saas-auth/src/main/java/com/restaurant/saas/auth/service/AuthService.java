package com.restaurant.saas.auth.service;

import com.restaurant.saas.api.infra.InfraFeignClient;
import com.restaurant.saas.api.infra.InfraLogDtos;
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
    private final InfraFeignClient infraClient;
    private final String jwtSecret;
    private final long accessExpireMinutes;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(SystemAuthFeignClient systemAuthClient,
                       InfraFeignClient infraClient,
                       @Value("${saas.jwt.secret}") String jwtSecret,
                       @Value("${saas.jwt.access-expire-minutes:30}") long accessExpireMinutes) {
        this.systemAuthClient = systemAuthClient;
        this.infraClient = infraClient;
        this.jwtSecret = jwtSecret;
        this.accessExpireMinutes = accessExpireMinutes;
    }

    public LoginResponse login(LoginRequest req) {
        return login(req, null, null);
    }

    public LoginResponse login(LoginRequest req, String ip, String ua) {
        String tenantCode = req.getTenantCode().trim();
        String username = req.getUsername().trim();
        SystemUserAuthDTO user;
        try {
            user = systemAuthClient.authUser(tenantCode, username);
        } catch (FeignException e) {
            log.warn("login auth lookup failed tenantCode={} username={} status={}",
                    tenantCode, username, e.status());
            recordLoginFail(resolveTenantId(tenantCode), 0L, username, "账号或密码错误", ip, ua);
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        if (user == null || !passwordEncoder.matches(req.getPassword(), user.getPasswordHash())) {
            Long tenantId = user != null && user.getTenantId() != null ? user.getTenantId() : resolveTenantId(tenantCode);
            Long userId = user != null && user.getUserId() != null ? user.getUserId() : 0L;
            recordLoginFail(tenantId, userId, username, "账号或密码错误", ip, ua);
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            recordLoginFail(user.getTenantId(), user.getUserId(), username, "账号已停用", ip, ua);
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号已停用");
        }

        UserContext ctx = new UserContext();
        ctx.setUserId(user.getUserId());
        ctx.setTenantId(user.getTenantId());
        ctx.setUsername(user.getUsername());
        ctx.setRoleCodes(user.getRoleCodes());
        ctx.setTenantMode(user.getTenantMode());
        ctx.setBrandId(user.getBrandId());
        ctx.setStoreIds(user.getStoreIds());
        ctx.setDataScope(user.getDataScope());
        ctx.setPermissions(user.getPermissions());

        String token = JwtUtil.createAccessToken(jwtSecret, accessExpireMinutes, ctx);
        try {
            systemAuthClient.touchLoginSuccess(user.getUserId());
        } catch (Exception e) {
            log.warn("touch login time failed userId={}", user.getUserId());
        }
        recordLogin(user.getTenantId(), user.getUserId(), username, 1, "", ip, ua);

        LoginResponse resp = new LoginResponse();
        resp.setAccessToken(token);
        resp.setExpiresIn(accessExpireMinutes * 60L);
        resp.setUserId(user.getUserId());
        resp.setTenantId(user.getTenantId());
        resp.setUsername(user.getUsername());
        resp.setDisplayName(user.getDisplayName());
        resp.setRoleCodes(user.getRoleCodes());
        resp.setDataScope(user.getDataScope());
        resp.setTenantMode(user.getTenantMode());
        resp.setBrandId(user.getBrandId());
        resp.setStoreIds(user.getStoreIds());
        resp.setPermissions(user.getPermissions());
        return resp;
    }

    /** 审计日志写入失败不影响登录主流程。 */
    private void recordLoginFail(Long tenantId, Long userId, String username, String reason, String ip, String ua) {
        recordLogin(tenantId, userId, username, 0, reason, ip, ua);
    }

    private void recordLogin(Long tenantId, Long userId, String username, int success, String reason, String ip, String ua) {
        try {
            InfraLogDtos.LoginLogDTO dto = new InfraLogDtos.LoginLogDTO();
            dto.setTenantId(tenantId == null ? 0L : tenantId);
            dto.setUserId(userId == null ? 0L : userId);
            dto.setUsername(username);
            dto.setSuccess(success);
            dto.setFailReason(reason);
            dto.setIp(ip);
            dto.setUa(ua);
            infraClient.recordLoginLog(dto);
        } catch (Exception e) {
            log.warn("record login log failed username={} err={}", username, e.getMessage());
        }
    }

    private Long resolveTenantId(String tenantCode) {
        try {
            Long id = systemAuthClient.resolveTenantId(tenantCode);
            return id == null ? 0L : id;
        } catch (Exception e) {
            log.warn("resolve tenantId failed tenantCode={} err={}", tenantCode, e.getMessage());
            return 0L;
        }
    }
}
