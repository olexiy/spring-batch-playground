-- Baseline: Tabelle existiert bereits. Nur als Dokumentation / für Clean-Installs.
CREATE TABLE IF NOT EXISTS behavior_assessment.customer_rating (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    migration_id    BIGINT       NOT NULL,
    batch_run_date  DATE         NOT NULL DEFAULT CURRENT_DATE,
    customer_number VARCHAR(20)  NOT NULL,
    first_name      VARCHAR(50)  NOT NULL,
    last_name       VARCHAR(50)  NOT NULL,
    date_of_birth   DATE         NOT NULL,
    age             SMALLINT     NOT NULL,
    email           VARCHAR(100) NOT NULL,
    phone           VARCHAR(20),
    country_code    CHAR(2)      NOT NULL,
    reliability     SMALLINT,
    processed_at    TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT uq_migration_per_run UNIQUE (migration_id, batch_run_date)
);
