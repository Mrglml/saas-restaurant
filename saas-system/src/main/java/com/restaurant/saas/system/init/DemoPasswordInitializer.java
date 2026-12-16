package com.restaurant.saas.system.init;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.system.entity.SysUser;
import com.restaurant.saas.system.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 演示环境初始化账号密码：种子 SQL 里密码是占位符 <BCrypt>，首次启动时用 BCrypt 写入。
 * 生产/测试环境关闭 saas.demo.init-passwords。
 */
@Component
public class DemoPasswordInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoPasswordInitializer.class);
    private static final String PLACEHOLDER = "<BCrypt>";

    private final SysUserMapper userMapper;
    private final boolean enabled;

    public DemoPasswordInitializer(SysUserMapper userMapper,
                                   @Value("${saas.demo.init-passwords:false}") boolean enabled) {
        this.userMapper = userMapper;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) return;
        List<SysUser> users = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getPasswordHash, PLACEHOLDER));
        if (users.isEmpty()) return;
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        String hash = encoder.encode("123456");
        for (SysUser u : users) {
            u.setPasswordHash(hash);
            userMapper.updateById(u);
        }
        log.info("demo passwords initialized: {} accounts set to default password", users.size());
    }
}
