package com.restaurant.saas.infra.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.infra.entity.InfraLoginLog;
import com.restaurant.saas.infra.mapper.InfraLoginLogMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/infra/login-logs")
public class LoginLogController {

    private final InfraLoginLogMapper loginLogMapper;

    public LoginLogController(InfraLoginLogMapper loginLogMapper) {
        this.loginLogMapper = loginLogMapper;
    }

    @GetMapping
@RequiresPermission("infra:loginlog:list")
    public R<PageResult<InfraLoginLog>> page(@RequestParam(defaultValue = "1") long pageNum,
                                             @RequestParam(defaultValue = "10") long pageSize,
                                             @RequestParam(required = false) String username,
                                             @RequestParam(required = false) Integer success) {
        Long tenantId = UserContextHolder.getTenantId();
        long size = Math.max(1, Math.min(pageSize, 100));
        LambdaQueryWrapper<InfraLoginLog> qw = new LambdaQueryWrapper<InfraLoginLog>()
                .eq(InfraLoginLog::getTenantId, tenantId == null ? 0L : tenantId)
                .like(username != null && !username.trim().isEmpty(), InfraLoginLog::getUsername, username == null ? null : username.trim())
                .eq(success != null, InfraLoginLog::getSuccess, success)
                .orderByDesc(InfraLoginLog::getId);
        Page<InfraLoginLog> page = loginLogMapper.selectPage(new Page<>(Math.max(1, pageNum), size), qw);
        return R.ok(PageResult.of(page.getTotal(), page.getRecords()));
    }
}
