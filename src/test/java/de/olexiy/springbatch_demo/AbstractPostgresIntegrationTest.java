package de.olexiy.springbatch_demo;

import org.junit.jupiter.api.Tag;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Shared base class for all PostgreSQL integration tests.
 * Starts a single PostgreSQL container (reused across all test classes) with
 * all three schemas: public (source), behavior_assessment (target), batch_metadata.
 * <p>
 * No external database required — Docker must be running.
 */
@Testcontainers
@Tag("integration")
abstract class AbstractPostgresIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("customers_source")
            .withUsername("postgres")
            .withPassword("postgres")
            .withInitScript("init-test-db.sql");

    @DynamicPropertySource
    static void configureDataSources(DynamicPropertyRegistry registry) {
        String url  = POSTGRES.getJdbcUrl();
        String user = POSTGRES.getUsername();
        String pass = POSTGRES.getPassword();

        registry.add("spring.datasource.source.jdbc-url",         () -> url + "?currentSchema=public");
        registry.add("spring.datasource.source.username",         () -> user);
        registry.add("spring.datasource.source.password",         () -> pass);

        registry.add("spring.datasource.target.jdbc-url",         () -> url + "?currentSchema=behavior_assessment");
        registry.add("spring.datasource.target.username",         () -> user);
        registry.add("spring.datasource.target.password",         () -> pass);

        registry.add("spring.datasource.batch-metadata.jdbc-url", () -> url + "?currentSchema=batch_metadata");
        registry.add("spring.datasource.batch-metadata.username", () -> user);
        registry.add("spring.datasource.batch-metadata.password", () -> pass);

        // Fresh test DB: run all Flyway migrations from scratch (no baseline skip)
        registry.add("spring.flyway.baseline-on-migrate", () -> "false");

        // Do not auto-launch the job on context startup — tests control execution explicitly
        registry.add("spring.batch.job.enabled", () -> "false");
    }
}
