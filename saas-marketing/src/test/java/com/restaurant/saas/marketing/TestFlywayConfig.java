package com.restaurant.saas.marketing;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 仅 CI 临时容器允许重建夹具。校验 Flyway 实际连接，不能只看配置里的库名。 */
@Configuration
public class TestFlywayConfig {
    @Bean
    public FlywayConfigurationCustomizer ciFlyway() {
        return configuration -> configuration.cleanDisabled(!"true".equals(System.getenv("GITHUB_ACTIONS")));
    }

    @Bean
    public FlywayMigrationStrategy rebuildCiFixtures() {
        return flyway -> {
            try (Connection db = flyway.getConfiguration().getDataSource().getConnection();
                 Statement stmt = db.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT @@hostname, DATABASE()")) {
                if (!"true".equals(System.getenv("GITHUB_ACTIONS"))
                        || !"disposable".equals(System.getenv("SAAS_CI_MYSQL"))
                        || !db.getMetaData().getURL().startsWith("jdbc:mysql://127.0.0.1:33306/saas_marketing?")
                        || !rs.next() || !"saas-ci-mysql".equals(rs.getString(1))
                        || !"saas_marketing".equals(rs.getString(2))) {
                    throw new IllegalStateException("拒绝重建 CI 临时实例以外的数据库");
                }
            } catch (SQLException e) {
                throw new IllegalStateException("无法确认 CI 临时实例", e);
            }
            flyway.clean();
            flyway.migrate();
        };
    }
}
