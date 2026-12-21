package com.restaurant.saas.auth.service;

import com.restaurant.saas.api.infra.InfraFeignClient;
import com.restaurant.saas.api.infra.InfraLogDtos;
import com.restaurant.saas.api.system.SystemAuthFeignClient;
import com.restaurant.saas.api.system.SystemUserAuthDTO;
import com.restaurant.saas.auth.dto.LoginRequest;
import com.restaurant.saas.auth.dto.LoginResponse;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录服务单测：Mockito 隔离 Feign，断言登录审计（成功 / 密码错误 / 账号不存在 / 查找异常 / 停用）
 * 均按口径写入 saas-infra，且审计或 touch 失败不影响登录主流程。
 */
class AuthServiceTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "123456";

    private SystemAuthFeignClient systemAuthClient;
    private InfraFeignClient infraClient;
    private AuthService authService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @BeforeEach
    void setUp() {
        systemAuthClient = mock(SystemAuthFeignClient.class);
        infraClient = mock(InfraFeignClient.class);
        authService = new AuthService(systemAuthClient, infraClient, SECRET, 30L);
    }

    private LoginRequest request(String password) {
        LoginRequest r = new LoginRequest();
        r.setTenantCode("weiduoduo");
        r.setUsername("chain_admin");
        r.setPassword(password);
        return r;
    }

    private SystemUserAuthDTO activeUser() {
        SystemUserAuthDTO u = new SystemUserAuthDTO();
        u.setUserId(1001L);
        u.setTenantId(1L);
        u.setTenantCode("weiduoduo");
        u.setUsername("chain_admin");
        u.setDisplayName("连锁管理员");
        u.setPasswordHash(encoder.encode(PASSWORD));
        u.setStatus(1);
        u.setRoleCodes(Arrays.asList("ADMIN", "STORE_MANAGER"));
        u.setDataScope("ALL");
        u.setBrandId(11L);
        u.setStoreIds(Arrays.asList(101L, 102L));
        u.setPermissions(Arrays.asList("member:member:list", "trade:order:list"));
        return u;
    }

    private InfraLogDtos.LoginLogDTO captureLoginLog() {
        ArgumentCaptor<InfraLogDtos.LoginLogDTO> captor = ArgumentCaptor.forClass(InfraLogDtos.LoginLogDTO.class);
        verify(infraClient).recordLoginLog(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("登录成功：返回令牌与租户/角色/门店上下文，并写 success=1 审计（ip/ua 透传）")
    void loginSuccessWritesLoginLogAndReturnsToken() {
        when(systemAuthClient.authUser("weiduoduo", "chain_admin")).thenReturn(activeUser());

        LoginResponse resp = authService.login(request(PASSWORD), "10.0.0.8", "UA-Test");

        assertThat(resp.getAccessToken()).isNotBlank();
        assertThat(resp.getExpiresIn()).isEqualTo(1800L);
        assertThat(resp.getUserId()).isEqualTo(1001L);
        assertThat(resp.getTenantId()).isEqualTo(1L);
        assertThat(resp.getUsername()).isEqualTo("chain_admin");
        assertThat(resp.getDisplayName()).isEqualTo("连锁管理员");
        assertThat(resp.getDataScope()).isEqualTo("ALL");
        assertThat(resp.getBrandId()).isEqualTo(11L);
        assertThat(resp.getStoreIds()).containsExactly(101L, 102L);
        assertThat(resp.getRoleCodes()).containsExactly("ADMIN", "STORE_MANAGER");
        // 权限点随登录响应返回并写入 JWT claim，供网关透传与接口级 RBAC 校验
        assertThat(resp.getPermissions()).containsExactly("member:member:list", "trade:order:list");
        com.restaurant.saas.common.context.UserContext parsed =
                com.restaurant.saas.common.util.JwtUtil.parse(SECRET, resp.getAccessToken());
        assertThat(parsed.getPermissions()).containsExactly("member:member:list", "trade:order:list");
        verify(systemAuthClient).touchLoginSuccess(1001L);

        InfraLogDtos.LoginLogDTO log = captureLoginLog();
        assertThat(log.getTenantId()).isEqualTo(1L);
        assertThat(log.getUserId()).isEqualTo(1001L);
        assertThat(log.getUsername()).isEqualTo("chain_admin");
        assertThat(log.getSuccess()).isEqualTo(1);
        assertThat(log.getFailReason()).isEmpty();
        assertThat(log.getIp()).isEqualTo("10.0.0.8");
        assertThat(log.getUa()).isEqualTo("UA-Test");
    }

    @Test
    @DisplayName("密码错误：报 40101 账号或密码错误，写 success=0 审计并带账号的 tenantId/userId")
    void loginWrongPasswordWritesFailLog() {
        when(systemAuthClient.authUser("weiduoduo", "chain_admin")).thenReturn(activeUser());

        BizException e = catchThrowableOfType(
                () -> authService.login(request("bad-password"), "10.0.0.9", "UA-Bad"), BizException.class);

        assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        assertThat(e.getMessage()).isEqualTo("账号或密码错误");
        verify(systemAuthClient, never()).touchLoginSuccess(anyLong());

        InfraLogDtos.LoginLogDTO log = captureLoginLog();
        assertThat(log.getTenantId()).isEqualTo(1L);
        assertThat(log.getUserId()).isEqualTo(1001L);
        assertThat(log.getUsername()).isEqualTo("chain_admin");
        assertThat(log.getSuccess()).isZero();
        assertThat(log.getFailReason()).isEqualTo("账号或密码错误");
        assertThat(log.getIp()).isEqualTo("10.0.0.9");
        assertThat(log.getUa()).isEqualTo("UA-Bad");
    }

    @Test
    @DisplayName("账号不存在：按租户编码解析 tenantId、userId=0，写失败审计")
    void loginUnknownUserWritesFailLog() {
        when(systemAuthClient.authUser("weiduoduo", "chain_admin")).thenReturn(null);
        when(systemAuthClient.resolveTenantId("weiduoduo")).thenReturn(7L);

        BizException e = catchThrowableOfType(
                () -> authService.login(request(PASSWORD), "10.0.0.10", "UA-Unknown"), BizException.class);

        assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        InfraLogDtos.LoginLogDTO log = captureLoginLog();
        assertThat(log.getTenantId()).isEqualTo(7L);
        assertThat(log.getUserId()).isZero();
        assertThat(log.getUsername()).isEqualTo("chain_admin");
        assertThat(log.getSuccess()).isZero();
        assertThat(log.getFailReason()).isEqualTo("账号或密码错误");
    }

    @Test
    @DisplayName("账号服务查找异常：仍写失败审计（租户解析失败归 0），并统一报 40101")
    void loginAuthLookupFailureWritesFailLog() {
        FeignException fe = mock(FeignException.class);
        when(fe.status()).thenReturn(500);
        doThrow(fe).when(systemAuthClient).authUser(anyString(), anyString());
        when(systemAuthClient.resolveTenantId("weiduoduo")).thenThrow(new RuntimeException("system down"));

        BizException e = catchThrowableOfType(
                () -> authService.login(request(PASSWORD), "10.0.0.11", null), BizException.class);

        assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        assertThat(e.getMessage()).isEqualTo("账号或密码错误");
        InfraLogDtos.LoginLogDTO log = captureLoginLog();
        assertThat(log.getTenantId()).isZero();
        assertThat(log.getUserId()).isZero();
        assertThat(log.getSuccess()).isZero();
        assertThat(log.getFailReason()).isEqualTo("账号或密码错误");
    }

    @Test
    @DisplayName("账号停用：报 40101 账号已停用，写失败审计 reason=账号已停用")
    void loginDisabledAccountWritesFailLog() {
        SystemUserAuthDTO user = activeUser();
        user.setStatus(0);
        when(systemAuthClient.authUser("weiduoduo", "chain_admin")).thenReturn(user);

        BizException e = catchThrowableOfType(
                () -> authService.login(request(PASSWORD), "10.0.0.12", "UA-Disabled"), BizException.class);

        assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        assertThat(e.getMessage()).isEqualTo("账号已停用");
        InfraLogDtos.LoginLogDTO log = captureLoginLog();
        assertThat(log.getTenantId()).isEqualTo(1L);
        assertThat(log.getUserId()).isEqualTo(1001L);
        assertThat(log.getSuccess()).isZero();
        assertThat(log.getFailReason()).isEqualTo("账号已停用");
    }

    @Test
    @DisplayName("审计写入失败：登录不失败，仍返回令牌")
    void loginToleratesInfraWriteFailure() {
        when(systemAuthClient.authUser("weiduoduo", "chain_admin")).thenReturn(activeUser());
        doThrow(new RuntimeException("infra down")).when(infraClient).recordLoginLog(any());

        LoginResponse resp = authService.login(request(PASSWORD), "10.0.0.13", "UA-InfraDown");

        assertThat(resp.getAccessToken()).isNotBlank();
        verify(infraClient).recordLoginLog(any());
    }

    @Test
    @DisplayName("touch 登录时间失败：登录不失败，审计仍写成功")
    void loginToleratesTouchLoginFailure() {
        when(systemAuthClient.authUser("weiduoduo", "chain_admin")).thenReturn(activeUser());
        doThrow(new RuntimeException("system down")).when(systemAuthClient).touchLoginSuccess(anyLong());

        LoginResponse resp = authService.login(request(PASSWORD), "10.0.0.14", "UA-TouchFail");

        assertThat(resp.getAccessToken()).isNotBlank();
        assertThat(captureLoginLog().getSuccess()).isEqualTo(1);
    }

    @Test
    @DisplayName("租户编码与用户名前后空格被裁剪后再鉴权")
    void loginTrimsTenantCodeAndUsername() {
        when(systemAuthClient.authUser("weiduoduo", "chain_admin")).thenReturn(activeUser());
        LoginRequest r = request(PASSWORD);
        r.setTenantCode("  weiduoduo ");
        r.setUsername(" chain_admin  ");

        LoginResponse resp = authService.login(r, "10.0.0.15", "UA-Trim");

        assertThat(resp.getAccessToken()).isNotBlank();
        verify(systemAuthClient).authUser("weiduoduo", "chain_admin");
    }
}
