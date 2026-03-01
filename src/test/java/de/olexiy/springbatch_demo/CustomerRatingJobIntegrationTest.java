package de.olexiy.springbatch_demo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.JobRepositoryTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for {@link CustomerRatingJobConfig}.
 * Uses Testcontainers — no external PostgreSQL required, only Docker must be running.
 * Run with: {@code ./mvnw test} (Docker required)
 * Unit tests only: {@code ./mvnw test -DexcludedGroups=integration}
 */
@SpringBatchTest
@SpringBootTest
class CustomerRatingJobIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired private JobLauncherTestUtils jobLauncherTestUtils;
    @Autowired private JobRepositoryTestUtils jobRepositoryTestUtils;
    @Autowired private Job customerRatingJob;

    private long runId = System.currentTimeMillis();

    @BeforeEach
    void setUp() {
        jobLauncherTestUtils.setJob(customerRatingJob);
    }

    @AfterEach
    void cleanUp() {
        jobRepositoryTestUtils.removeJobExecutions();
    }

    @Test
    void jobCompletesSuccessfully() throws Exception {
        JobExecution execution = runJob();
        assertEquals("COMPLETED", execution.getExitStatus().getExitCode());
    }

    @Test
    void allWorkerStepsComplete() throws Exception {
        JobExecution execution = runJob();

        var workerSteps = execution.getStepExecutions().stream()
                .filter(s -> s.getStepName().startsWith("workerStep:"))
                .toList();

        assertFalse(workerSteps.isEmpty(), "Expected at least one workerStep partition");
        workerSteps.forEach(s ->
                assertEquals("COMPLETED", s.getExitStatus().getExitCode(),
                        "Step " + s.getStepName() + " should be COMPLETED"));
    }

    @Test
    void readCountEqualsWriteCount() throws Exception {
        JobExecution execution = runJob();

        var workerSteps = execution.getStepExecutions().stream()
                .filter(s -> s.getStepName().startsWith("workerStep:"))
                .toList();

        long totalRead  = workerSteps.stream().mapToLong(StepExecution::getReadCount).sum();
        long totalWrite = workerSteps.stream().mapToLong(StepExecution::getWriteCount).sum();

        assertEquals(totalRead, totalWrite, "Every read record must be written");
    }

    @Test
    void idempotencySecondRunCompletesSuccessfully() throws Exception {
        JobExecution first = runJob();
        assertEquals("COMPLETED", first.getExitStatus().getExitCode(), "First run must complete");

        JobExecution second = runJob();
        assertEquals("COMPLETED", second.getExitStatus().getExitCode(), "Second run must complete");
    }

    @Test
    void noSkipsWithCleanData() throws Exception {
        JobExecution execution = runJob();

        long totalSkip = execution.getStepExecutions().stream()
                .filter(s -> s.getStepName().startsWith("workerStep:"))
                .mapToLong(StepExecution::getSkipCount)
                .sum();

        assertEquals(0, totalSkip, "No records should be skipped with clean source data");
    }

    // ── helper ────────────────────────────────────────────────────────────────

    private JobExecution runJob() throws Exception {
        JobParameters params = new JobParametersBuilder()
                .addLong("run.id", runId++)
                .toJobParameters();
        return jobLauncherTestUtils.launchJob(params);
    }
}
