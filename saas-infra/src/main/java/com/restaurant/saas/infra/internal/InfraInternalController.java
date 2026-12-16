package com.restaurant.saas.infra.internal;

import com.restaurant.saas.common.result.R;
import com.restaurant.saas.infra.entity.InfraLoginLog;
import com.restaurant.saas.infra.entity.InfraOperLog;
import com.restaurant.saas.infra.mapper.InfraLoginLogMapper;
import com.restaurant.saas.infra.mapper.InfraOperLogMapper;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * 审计日志内部写入接口（仅供 auth / gateway 等同集群服务调用，网关不转发 /internal/**）。
 * 所有字段做长度截断，避免日志超长导致写入失败。
 */
@RestController
@RequestMapping("/internal/infra")
public class InfraInternalController {
    private final InfraLoginLogMapper loginLogMapper;
    private final InfraOperLogMapper operLogMapper;

    public InfraInternalController(InfraLoginLogMapper loginLogMapper, InfraOperLogMapper operLogMapper) {
        this.loginLogMapper = loginLogMapper;
        this.operLogMapper = operLogMapper;
    }

    @PostMapping("/login-logs")
    public R<Void> recordLoginLog(@RequestBody InfraLoginLog req) {
        InfraLoginLog e = new InfraLoginLog();
        e.setTenantId(req.getTenantId() == null ? 0L : req.getTenantId());
        e.setUserId(req.getUserId() == null ? 0L : req.getUserId());
        e.setUsername(cut(req.getUsername(), 64));
        e.setSuccess(req.getSuccess() != null && req.getSuccess() == 1 ? 1 : 0);
        e.setFailReason(cut(req.getFailReason(), 64));
        e.setIp(normalizeIp(req.getIp()));
        e.setUa(cut(req.getUa(), 256));
        e.setCreatedAt(LocalDateTime.now());
        loginLogMapper.insert(e);
        return R.ok();
    }

    @PostMapping("/oper-logs")
    public R<Void> recordOperLog(@RequestBody InfraOperLog req) {
        InfraOperLog e = new InfraOperLog();
        e.setTenantId(req.getTenantId() == null ? 0L : req.getTenantId());
        e.setUserId(req.getUserId() == null ? 0L : req.getUserId());
        e.setModule(cut(req.getModule(), 32));
        e.setAction(cut(req.getAction(), 64));
        e.setMethod(cut(req.getMethod(), 8));
        e.setUri(cut(req.getUri(), 256));
        e.setRequestSummary(cut(req.getRequestSummary(), 1024));
        e.setResponseCode(req.getResponseCode() == null ? 0 : req.getResponseCode());
        e.setCostMs(req.getCostMs() == null ? 0 : req.getCostMs());
        e.setTraceId(cut(req.getTraceId(), 64));
        e.setIp(normalizeIp(req.getIp()));
        e.setCreatedAt(LocalDateTime.now());
        operLogMapper.insert(e);
        return R.ok();
    }

    /** 本机回环 IPv6 展示归一为 127.0.0.1。 */
    private static String normalizeIp(String ip) {
        if (ip == null) return "";
        String t = ip.trim();
        if ("0:0:0:0:0:0:0:1".equals(t) || "::1".equals(t) || "[0:0:0:0:0:0:0:1]".equals(t)) return "127.0.0.1";
        return cut(t, 64);
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }
}
