package com.restaurant.saas.system;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_system?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "spring.flyway.locations=classpath:db/migration",
        "saas.demo.init-passwords=false",
        "logging.level.root=WARN"
})
class ProductionMigrationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void productionSchemaHasNoDemoGrants() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_menu", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_menu WHERE id IN (69,70)", Integer.class)).isEqualTo(2);
    }
}
