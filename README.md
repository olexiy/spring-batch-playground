# Spring Batch 6 — Customer Rating Batch

High-throughput batch job that reads from a `customer` table, calculates a reliability score
per customer, and writes the results to `behavior_assessment.customer_rating`.

**Stack:** Spring Boot 4.0.3 / Spring Batch 6.0.2 / Java 21 / PostgreSQL 17 / Maven

---

## 1. Project Overview

| Aspect | Detail |
|---|---|
| Source table | `public.customer` (30M rows, read-only) |
| Target table | `behavior_assessment.customer_rating` |
| Architecture | Single pod, partitioned step (16 partitions, configurable threads) |
| Idempotency | `ON CONFLICT (migration_id, batch_run_date) DO NOTHING` |
| Error handling | Fault-tolerant: retry 3× on transient errors, skip up to 1000 data-integrity violations |
| Observability | Actuator `/health`, `/prometheus`, `/info` + custom Micrometer gauges |
| Deployment target | OpenShift CronJob (`0 2 * * *`) |

### Architecture diagram

```
customerRatingJob
  ├─ truncateStep          (wipes behavior_assessment.customer_rating before each run)
  └─ managerStep
       └─ workerStep ×16   (ThreadPoolTaskExecutor)
            ├─ JdbcPagingItemReader   ← sourceDataSource  (public.customer)
            ├─ ItemProcessor          ← calculates reliability score
            └─ JdbcBatchItemWriter    → targetDataSource  (behavior_assessment.customer_rating)
```

### Reliability score logic

| Age bracket | Score |
|---|---:|
| ≤ 25 | 60 |
| 26–40 | 85 |
| 41–60 | 90 |
| > 60 | 70 |

---

## 2. Quickstart

### 2a. Start PostgreSQL

```powershell
docker run -d `
  --name postgres-test `
  -e POSTGRES_PASSWORD=postgres `
  -e POSTGRES_DB=customers_source `
  -p 5432:5432 `
  -v pgdata:/var/lib/postgresql/data `
  postgres:17
```

### 2b. Create schemas

```sql
CREATE SCHEMA IF NOT EXISTS customers_source;
CREATE SCHEMA IF NOT EXISTS behavior_assessment;
CREATE SCHEMA IF NOT EXISTS batch_metadata;
```

### 2c. Create source table

```sql
CREATE TABLE customer (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_number VARCHAR(20)  NOT NULL,
    first_name      VARCHAR(50)  NOT NULL,
    last_name       VARCHAR(50)  NOT NULL,
    date_of_birth   DATE         NOT NULL,
    age             SMALLINT     NOT NULL,
    email           VARCHAR(100) NOT NULL,
    phone           VARCHAR(20),
    street          VARCHAR(100) NOT NULL,
    city            VARCHAR(50)  NOT NULL,
    postal_code     VARCHAR(10)  NOT NULL,
    country_code    CHAR(2)      NOT NULL DEFAULT 'DE',
    reliability     SMALLINT,
    created_at      TIMESTAMP    NOT NULL DEFAULT now()
);
```

Target schema (`behavior_assessment.customer_rating`) and error log are managed by Flyway
and created automatically on first startup.

### 2d. Generate test data (30M records, ~3–5 min)

```sql
TRUNCATE public.customer;

INSERT INTO public.customer (
    customer_number, first_name, last_name, date_of_birth, age,
    email, phone, street, city, postal_code, country_code
)
SELECT
    'CUST-' || gs,
    'FirstName-' || (gs % 1000),
    'LastName-'  || (gs % 500),
    (CURRENT_DATE - INTERVAL '1 day' * (20 * 365 + (gs % 50 * 365))),
    20 + (gs % 70),
    'email' || gs || '@test.com',
    '+49' || (1000000000 + gs % 900000000),
    'Street '    || (gs % 10000),
    'City-'      || (gs % 1000),
    LPAD((gs % 99999)::text, 5, '0'),
    CASE gs % 5
        WHEN 0 THEN 'DE' WHEN 1 THEN 'AT' WHEN 2 THEN 'CH'
        WHEN 3 THEN 'FR' ELSE 'NL'
    END
FROM generate_series(1, 30000000) gs;
```

### 2e. Run the job

```bash
./mvnw spring-boot:run
```

The job starts automatically. Results are appended to `performance-log.md`.

### 2f. Optional PostgreSQL tuning for bulk inserts

```sql
SET work_mem = '256MB';
SET synchronous_commit = OFF;
SET maintenance_work_mem = '512MB';
```

---

## 3. Configuration reference

All `batch.*` properties are in `src/main/resources/application.yml`.

| Property | Default | Description |
|---|---|---|
| `batch.core-threads` | `4` | Worker thread pool core size |
| `batch.grid-size` | `16` | Number of partitions |
| `batch.chunk-size` | `500` | Chunk size = page size (keep equal) |
| `batch.performance-log.path` | `performance-log.md` | Performance report file path (override via env `BATCH_PERFORMANCE__LOG_PATH`) |
| `spring.datasource.source.hikari.maximum-pool-size` | `10` | Source pool (≥ core-threads + 2) |
| `spring.datasource.target.hikari.maximum-pool-size` | `20` | Target pool (≥ grid-size + 4) |
| `spring.datasource.batch-metadata.hikari.maximum-pool-size` | `5` | Batch metadata pool |

---

## 4. Tests

### 4a. Unit tests (no Docker, no database required)

```bash
./mvnw test -DexcludedGroups=integration
```

| Test class | Coverage |
|---|---|
| `CustomerProcessorTest` | `calculateReliability` boundary values, field mapping |
| `PartitionCalculationTest` | `buildPartitions()` — range math, overlap, coverage, overflow |
| `ErrorProtocolListenerTest` | Skip logging: phases READ/PROCESS/WRITE, null message guard |

### 4b. Integration tests (Docker required — Testcontainers starts PostgreSQL automatically)

```bash
./mvnw test
```

No manual PostgreSQL setup needed. Testcontainers pulls `postgres:17`, creates schemas,
and seeds 5 test records via `src/test/resources/init-test-db.sql`.

| Test class | Coverage |
|---|---|
| `CustomerRatingJobIntegrationTest` | Full job lifecycle, step statuses, read=write, idempotency, skip count |
| `SpringbatchDemoApplicationTests` | Spring context loads (job does NOT auto-run in tests) |

> **Note:** Integration tests start a PostgreSQL container (first run pulls ~200 MB).
> Subsequent runs reuse the cached image. Tag: `@Tag("integration")`.

### 4c. OCI Image build

```bash
./mvnw spring-boot:build-image
```

Builds a layered OCI image tagged `rating-batch:0.0.1-SNAPSHOT`. Requires Docker.
JVM flags (`-XX:MaxRAMPercentage=75 -XX:+UseG1GC`) should be set via `JAVA_TOOL_OPTIONS`
in the OpenShift manifest, not baked into the image.

### 4d. Health probe endpoints (after `spring-boot:run`)

```bash
curl localhost:8080/actuator/health/liveness
curl localhost:8080/actuator/health/readiness
```

OpenShift probe config (reference):
- Liveness: `GET /actuator/health/liveness`, `initialDelaySeconds: 30`
- Readiness: `GET /actuator/health/readiness`, `initialDelaySeconds: 10`

### 4e. Testing rule

**Tests are written alongside every code change.** When adding or modifying production code:
1. Write or update unit tests first (no Spring context, fast).
2. Add integration tests for job-level behaviour changes.
3. Never skip tests to "fix later" — a failing test is a blocker.

---

## 5. Performance baseline

| Dataset | Threads | Duration | Throughput |
|---|---|---|---|
| 10M records | 4 core / 16 max | ~70 s | ~145 000 rec/s |

Results are appended to `performance-log.md` after each run.

---

## 6. Critical notes

### Edge cases handled

| Scenario | Behaviour |
|---|---|
| Empty `customer` table | `IllegalStateException` with clear message — job aborts early |
| `date_of_birth` is NULL | Mapped to `null` (no NPE) |
| Exception with `getMessage() == null` | Error log uses `getClass().getSimpleName()` as fallback |
| Thread pool overload | `CallerRunsPolicy` — manager thread runs partition, no `TaskRejectedException` |

### Re-run on the same day

The job truncates the target table at the start of every run, then re-inserts everything.
`ON CONFLICT (migration_id, batch_run_date) DO NOTHING` prevents duplicate rows if a worker
step is retried mid-run (pod crash / restart scenario).

### Flyway (behavior_assessment schema)

- Migrations: `src/main/resources/db/migration/V*.sql`
- `V1__create_customer_rating.sql` — marked as baseline (already applied)
- `V2__create_batch_error_log.sql` — applied on first startup

### Verify after a run

```sql
-- Result count
SELECT COUNT(*) FROM behavior_assessment.customer_rating;

-- Error summary (should be 0 with clean data)
SELECT COUNT(*), phase FROM behavior_assessment.batch_error_log GROUP BY phase;

-- Flyway history
SELECT * FROM behavior_assessment.flyway_schema_history;
```
