package com.restaurant.saas.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.system.entity.SysUser;
import com.restaurant.saas.system.mapper.SysUserMapper;
import com.restaurant.saas.system.vo.UserVO;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

@Service
public class SysUserService {

    private final SysUserMapper userMapper;

    public SysUserService(SysUserMapper userMapper) {
        this.userMapper = userMapper;
    }

    public PageResult<UserVO> page(Long tenantId, long pageNum, long pageSize, String keyword) {
        long size = Math.max(1, Math.min(pageSize, 100));
        LambdaQueryWrapper<SysUser> qw = new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getTenantId, tenantId)
                .orderByDesc(SysUser::getId);
        if (StringUtils.hasText(keyword)) {
            qw.and(w -> w.like(SysUser::getUsername, keyword).or().like(SysUser::getDisplayName, keyword));
        }
        Page<SysUser> page = userMapper.selectPage(new Page<>(Math.max(1, pageNum), size), qw);
        List<UserVO> list = new ArrayList<>();
        for (SysUser u : page.getRecords()) {
            UserVO vo = new UserVO();
            vo.setId(u.getId());
            vo.setUsername(u.getUsername());
            vo.setDisplayName(u.getDisplayName());
            vo.setPhone(u.getPhone());
            vo.setStatus(u.getStatus());
            vo.setLastLoginAt(u.getLastLoginAt());
            vo.setCreatedAt(u.getCreatedAt());
            list.add(vo);
        }
        return PageResult.of(page.getTotal(), list);
    }
}
