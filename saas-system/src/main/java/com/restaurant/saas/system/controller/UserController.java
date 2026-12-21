package com.restaurant.saas.system.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.system.service.SysUserService;
import com.restaurant.saas.system.vo.UserVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/system/users")
public class UserController {

    private final SysUserService userService;

    public UserController(SysUserService userService) {
        this.userService = userService;
    }

    @GetMapping
@RequiresPermission("system:user:list")
    public R<PageResult<UserVO>> page(@RequestParam(defaultValue = "1") long pageNum,
                                      @RequestParam(defaultValue = "10") long pageSize,
                                      @RequestParam(required = false) String keyword) {
        Long tenantId = UserContextHolder.getTenantId();
        return R.ok(userService.page(tenantId, pageNum, pageSize, keyword));
    }
}
