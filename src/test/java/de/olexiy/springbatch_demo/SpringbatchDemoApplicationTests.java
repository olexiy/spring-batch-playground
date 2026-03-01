package de.olexiy.springbatch_demo;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Verifies that the Spring application context starts successfully.
 * Uses Testcontainers — no external PostgreSQL required, only Docker must be running.
 * The job does NOT run automatically (spring.batch.job.enabled=false set by base class).
 */
@SpringBootTest
class SpringbatchDemoApplicationTests extends AbstractPostgresIntegrationTest {

    @Test
    void contextLoads() {
    }
}
