package com.restaurant.saas.infra.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.infra.entity.InfraOperLog;
import com.restaurant.saas.infra.mapper.InfraOperLogMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/infra/oper-logs")
public class OperLogController {

    private final InfraOperLogMapper operLogMapper;

    public OperLogController(InfraOperLogMapper operLogMapper) {
        this.operLogMapper = operLogMapper;
    }

    @GetMapping
@RequiresPermission("infra:operlog:list")
    public R<PageResult<InfraOperLog>> page(@RequestParam(defaultValue = "1") long pageNum,
                                            @RequestParam(defaultValue = "10") long pageSize,
                                            @RequestParam(required = false) String module,
                                            @RequestParam(required = false) String method,
                                            @RequestParam(required = false) String uri) {
        Long tenantId = UserContextHolder.getTenantId();
        long size = Math.max(1, Math.min(pageSize, 100));
        boolean hasModule = module != null && !module.trim().isEmpty();
        boolean hasMethod = method != null && !method.trim().isEmpty();
        boolean hasUri = uri != null && !uri.trim().isEmpty();
        LambdaQueryWrapper<InfraOperLog> qw = new LambdaQueryWrapper<InfraOperLog>()
                .eq(InfraOperLog::getTenantId, tenantId == null ? 0L : tenantId)
                .eq(hasModule, InfraOperLog::getModule, hasModule ? module.trim() : null)
                .eq(hasMethod, InfraOperLog::getMethod, hasMethod ? method.trim().toUpperCase() : null)
                .like(hasUri, InfraOperLog::getUri, hasUri ? uri.trim() : null)
                .orderByDesc(InfraOperLog::getId);
        Page<InfraOperLog> page = operLogMapper.selectPage(new Page<>(Math.max(1, pageNum), size), qw);
        return R.ok(PageResult.of(page.getTotal(), page.getRecords()));
    }
}
