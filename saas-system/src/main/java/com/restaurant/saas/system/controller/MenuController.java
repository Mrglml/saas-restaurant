package com.restaurant.saas.system.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.system.entity.SysMenu;
import com.restaurant.saas.system.mapper.SysMenuMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/system/menus")
public class MenuController {

    private final SysMenuMapper menuMapper;

    public MenuController(SysMenuMapper menuMapper) {
        this.menuMapper = menuMapper;
    }

    @GetMapping
@RequiresPermission("system:menu:list")
    public R<List<SysMenu>> list() {
        return R.ok(menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .eq(SysMenu::getStatus, 1).orderByAsc(SysMenu::getParentId, SysMenu::getSort)));
    }
}
