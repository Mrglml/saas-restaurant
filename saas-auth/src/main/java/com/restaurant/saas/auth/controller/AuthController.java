package com.restaurant.saas.auth.controller;

import com.restaurant.saas.auth.dto.LoginRequest;
import com.restaurant.saas.auth.dto.LoginResponse;
import com.restaurant.saas.auth.service.AuthService;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public R<LoginResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest request) {
        return R.ok(authService.login(req, clientIp(request), request.getHeader("User-Agent")));
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.trim().isEmpty()) {
            int comma = ip.indexOf(',');
            ip = comma > 0 ? ip.substring(0, comma) : ip;
            return ip.trim();
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.trim().isEmpty()) return ip.trim();
        String remote = request.getRemoteAddr();
        return "0:0:0:0:0:0:0:1".equals(remote) || "::1".equals(remote) ? "127.0.0.1" : remote;
    }

    @GetMapping("/me")
    public R<UserContext> me() {
        return R.ok(UserContextHolder.require());
    }
}
