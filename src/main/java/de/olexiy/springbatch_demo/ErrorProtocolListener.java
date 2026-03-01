package de.olexiy.springbatch_demo;

import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.listener.SkipListener;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

@Component
@StepScope
public class ErrorProtocolListener implements SkipListener<CustomerSource, CustomerRating> {

    private final JdbcTemplate jdbc;
    private final long jobRunId;

    public ErrorProtocolListener(@Qualifier("targetDataSource") DataSource ds,
                                 @Value("#{stepExecution.jobExecution.jobId}") long jobRunId) {
        this.jdbc = new JdbcTemplate(ds);
        this.jobRunId = jobRunId;
    }

    // Package-private constructor for unit tests
    ErrorProtocolListener(JdbcTemplate jdbc, long jobRunId) {
        this.jdbc = jdbc;
        this.jobRunId = jobRunId;
    }

    @Override
    public void onSkipInRead(Throwable t) {
        log("READ", null, t);
    }

    @Override
    public void onSkipInProcess(CustomerSource item, Throwable t) {
        log("PROCESS", item.id(), t);
    }

    @Override
    public void onSkipInWrite(CustomerRating item, Throwable t) {
        log("WRITE", item.migrationId(), t);
    }

    private void log(String phase, Long recordId, Throwable t) {
        jdbc.update("""
            INSERT INTO behavior_assessment.batch_error_log
                (job_run_id, record_id, phase, error_class, error_message)
            VALUES (?, ?, ?, ?, ?)
            """,
            jobRunId, recordId, phase,
            t.getClass().getName(),
            t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
    }
}
