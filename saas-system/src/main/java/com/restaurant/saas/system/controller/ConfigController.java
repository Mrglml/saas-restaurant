package com.restaurant.saas.system.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.system.entity.SysConfig;
import com.restaurant.saas.system.mapper.SysConfigMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/system/configs")
public class ConfigController {

    private final SysConfigMapper configMapper;

    public ConfigController(SysConfigMapper configMapper) {
        this.configMapper = configMapper;
    }

    /** 取值顺序：租户配置优先，其次平台默认（tenant_id=0）。 */
    @GetMapping("/{key}")
@RequiresPermission("system:config:list")
    public R<String> get(@PathVariable("key") String key) {
        Long tenantId = UserContextHolder.getTenantId();
        SysConfig cfg = configMapper.selectOne(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, key)
                .in(SysConfig::getTenantId, 0L, tenantId)
                .orderByDesc(SysConfig::getTenantId)
                .last("LIMIT 1"));
        if (cfg == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "配置不存在: " + key);
        }
        return R.ok(cfg.getConfigValue());
    }
}
