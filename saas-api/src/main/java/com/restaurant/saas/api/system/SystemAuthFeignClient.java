package com.restaurant.saas.api.system;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** saas-auth / saas-gateway 调用 saas-system 的内部接口（本地无 Nacos 时用 saas.system.url 直连）。 */
@FeignClient(name = "saas-system", url = "${saas.system.url:}", path = "/internal/system")
public interface SystemAuthFeignClient {

    @GetMapping("/users/auth")
    SystemUserAuthDTO authUser(@RequestParam("tenantCode") String tenantCode,
                               @RequestParam("username") String username);

    @PostMapping("/users/{userId}/login-success")
    void touchLoginSuccess(@PathVariable("userId") Long userId);

    /** 按租户编码解析租户 ID（失败登录埋点用）；不存在返回 0。 */
    @GetMapping("/tenants/resolve")
    Long resolveTenantId(@RequestParam("tenantCode") String tenantCode);
}
