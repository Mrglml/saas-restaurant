package com.restaurant.saas.marketing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 集成测试数据库策略（仅测试类路径生效）：测试类通过 @DirtiesContext 关闭上下文后，
 * 每次新建上下文时先 Flyway clean 再 migrate，保证结构与种子数据总是干净状态。
 * 数据源必须指向 MySQL 测试库（库名以 _test 结尾），避免误清开发库或生产库。
 */
@Configuration
public class TestFlywayConfig {

    @Bean
    public FlywayConfigurationCustomizer testFlywayCleanEnabled() {
        return configuration -> configuration.cleanDisabled(false);
    }

    @Bean
    public FlywayMigrationStrategy testCleanMigrateStrategy(@Value("${spring.datasource.url}") String url) {
        if (!url.startsWith("jdbc:mysql:") || !isTestDatabase(url)) {
            throw new IllegalStateException("测试仅允许连接 MySQL 测试库（库名以 _test 结尾），当前数据源: " + url);
        }
        return flyway -> {
            flyway.clean();
            flyway.migrate();
        };
    }

    private static boolean isTestDatabase(String url) {
        int query = url.indexOf('?');
        String base = query >= 0 ? url.substring(0, query) : url;
        int slash = base.lastIndexOf('/');
        String database = slash >= 0 ? base.substring(slash + 1) : "";
        return database.endsWith("_test");
    }
}
