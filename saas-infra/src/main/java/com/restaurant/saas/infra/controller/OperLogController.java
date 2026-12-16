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

@RestController
@RequestMapping("/api/infra/oper-logs")
public class OperLogController {

    private final InfraOperLogMapper operLogMapper;

    public OperLogController(InfraOperLogMapper operLogMapper) {
        this.operLogMapper = operLogMapper;
    }

    @GetMapping
    public R<PageResult<InfraOperLog>> page(@RequestParam(defaultValue = "1") long pageNum,
                                            @RequestParam(defaultValue = "10") long pageSize) {
        Long tenantId = UserContextHolder.getTenantId();
        long size = Math.max(1, Math.min(pageSize, 100));
        Page<InfraOperLog> page = operLogMapper.selectPage(new Page<>(Math.max(1, pageNum), size),
                new LambdaQueryWrapper<InfraOperLog>()
                        .eq(InfraOperLog::getTenantId, tenantId)
                        .orderByDesc(InfraOperLog::getId));
        return R.ok(PageResult.of(page.getTotal(), page.getRecords()));
    }
}
