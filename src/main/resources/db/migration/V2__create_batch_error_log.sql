CREATE TABLE IF NOT EXISTS behavior_assessment.batch_error_log (
    id            BIGSERIAL PRIMARY KEY,
    job_run_id    BIGINT,
    record_id     BIGINT,
    phase         VARCHAR(20)  NOT NULL,   -- READ / PROCESS / WRITE
    error_class   VARCHAR(200),
    error_message TEXT,
    occurred_at   TIMESTAMP    NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_error_log_occurred ON behavior_assessment.batch_error_log (occurred_at);
CREATE INDEX IF NOT EXISTS idx_error_log_phase    ON behavior_assessment.batch_error_log (phase);
