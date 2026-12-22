package com.tabletap.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Same startup and migrations against the official PostgreSQL image. Needs Docker, so it is tagged
 * "containers": skipped by a plain {@code ./mvnw verify}, run in GitHub Actions with {@code -Pcontainers}.
 */
@Tag("containers")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"combined", "test"})
class RealPostgresContainerTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void migratesEveryModuleSchemaOnTheOfficialImage() {
        assertThat(jdbc.queryForObject("show server_version", String.class)).startsWith("18");
        for (String module : List.of("identity", "catalog", "ordering", "realtime", "notification")) {
            assertThat(jdbc.queryForObject(
                    "select count(*) from information_schema.tables where table_schema = ? and table_name = 'flyway_schema_history'",
                    Integer.class, module)).isEqualTo(1);
        }
    }
}
