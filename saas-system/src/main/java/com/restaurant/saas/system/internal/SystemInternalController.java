package com.restaurant.saas.system.internal;

import com.restaurant.saas.api.system.SystemUserAuthDTO;
import com.restaurant.saas.system.service.SystemAuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 仅供同集群服务 Feign 调用的内部接口（网关不转发 /internal/**）。 */
@RestController
@RequestMapping("/internal/system")
public class SystemInternalController {

    private final SystemAuthService authService;

    public SystemInternalController(SystemAuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/users/auth")
    public SystemUserAuthDTO authUser(@RequestParam("tenantCode") String tenantCode,
                                      @RequestParam("username") String username) {
        return authService.getAuthUser(tenantCode, username);
    }

    @GetMapping("/tenants/resolve")
    public Long resolveTenantId(@RequestParam("tenantCode") String tenantCode) {
        return authService.resolveTenantId(tenantCode);
    }

    @PostMapping("/users/{userId}/login-success")
    public void touchLoginSuccess(@PathVariable("userId") Long userId) {
        authService.touchLoginSuccess(userId);
    }

    @GetMapping("/users/current")
    public com.restaurant.saas.common.context.UserContext current(@RequestParam("tenantId") Long tenant,
                                                                  @RequestParam("userId") Long user) {
        return authService.current(tenant,user);
    }
}
