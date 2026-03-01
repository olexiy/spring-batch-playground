# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Spring Batch 6 playground for high-throughput batch processing (target: 50M+ records). Reads from a `customer` table, calculates a reliability score per customer, and writes results to `behavior_assessment.customer_rating`. Detailed implementation plan: `batch-processing-plan.md`.

Stack: **Spring Boot 4.0.3 / Spring Batch 6.0.2 / Java 21 / PostgreSQL 17 / Maven**

## Commands

```bash
# Build
./mvnw clean package

# Run application
./mvnw spring-boot:run

# Run unit tests only (no Docker, no DB required)
./mvnw test -DexcludedGroups=integration

# Run all tests (Docker must be running — Testcontainers starts PostgreSQL automatically)
./mvnw test

# Build OCI image (Docker must be running)
./mvnw spring-boot:build-image

# Run a single test class
./mvnw test -Dtest=SpringbatchDemoApplicationTests

# Run a single test method
./mvnw test -Dtest=SpringbatchDemoApplicationTests#contextLoads
```

## Local PostgreSQL Setup

```powershell
docker run -d --name postgres-test -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=customers_source -p 5432:5432 -v pgdata:/var/lib/postgresql/data postgres:17
```

Then create schemas (Spring Batch DDL is auto-applied to `batch_metadata` on startup):

```sql
CREATE SCHEMA IF NOT EXISTS customers_source;
CREATE SCHEMA IF NOT EXISTS behavior_assessment;
CREATE SCHEMA IF NOT EXISTS batch_metadata;
```

## Spring Boot 4 / Spring Batch 6 — Critical Gotchas

These are breaking changes that are easy to get wrong:

| Pitfall | Correct approach |
|---|---|
| `@EnableBatchProcessing` | **Do not use** — Boot 4 manages Batch infrastructure automatically; using it disables autoconfiguration |
| `JobBuilderFactory` / `StepBuilderFactory` | **Removed** — use `new JobBuilder("name", repo)` / `new StepBuilder("name", repo)` directly |
| Package changes: `Job`, `Step` | Moved to `o.s.batch.core.job.Job` / `o.s.batch.core.step.Step` (was `o.s.batch.core.*`) |
| Package changes: items | `ItemProcessor`, `JdbcPagingItemReader`, `JdbcBatchItemWriter`, `ExecutionContext`, `Order` moved to `org.springframework.batch.infrastructure.item.*` |
| Package changes: `Partitioner` | `org.springframework.batch.core.partition.Partitioner` (no `support` subpackage for the interface) |
| Package changes: `JobExecution` | `org.springframework.batch.core.job.JobExecution` |
| Package changes: `JobExecutionListener` | `org.springframework.batch.core.listener.JobExecutionListener` |
| Package changes: `StepExecution` | `org.springframework.batch.core.step.StepExecution` |
| `JdbcPagingItemReaderBuilder.build()` | Throws checked `Exception` — add `throws Exception` to the `@Bean` method and to any method that calls it (`workerStep`) |
| `chunk(int, TransactionManager)` | **Deprecated in Batch 6** — use `.chunk(int).reader(...).writer(...).transactionManager(tx)` instead (`ChunkOrientedStepBuilder`) |
| `spring-boot-starter-batch` alone | Stores metadata **in-memory only**; must add `spring-boot-starter-batch-jdbc` for DB-backed `JobRepository` |
| `spring.batch.jdbc.*` properties | Only available when `spring-boot-starter-batch-jdbc` is on the classpath |
| Custom DataSource prefix + HikariCP | Use `jdbc-url`, not `url` — Boot only translates `url→jdbcUrl` for `spring.datasource.*` |
| `isolation-level-for-create` value | `READ_COMMITTED` — **not** `ISOLATION_READ_COMMITTED` |
| `spring-boot-starter-data-jdbc` | **Not needed** — brings Spring Data JDBC repositories; `spring-boot-starter-jdbc` is sufficient for `JdbcTemplate` |
| Job re-runs with same parameters | Spring Batch rejects restart if `JobInstance` with identical parameters is already `COMPLETED`; include `batch_run_date` as a `JobParameter` for daily re-runs |
| Flyway with `flyway-core` only | **Spring Boot 4 broke this** — autoconfiguration moved to `spring-boot-starter-flyway`; adding only `flyway-core` means Flyway never runs (no logs, no errors, table simply doesn't exist) |
| Testcontainers 2.0.x artifact IDs | Module names changed: `testcontainers-junit-jupiter`, `testcontainers-postgresql` (no longer `junit-jupiter`, `postgresql`); let Spring Boot BOM manage the version |
| Actuator HTTP port 8080 | `spring-boot-starter-actuator` alone does NOT start an HTTP server. Add `spring-boot-starter-webflux` to open port 8080 (Netty) for Kubernetes liveness/readiness probes |

## Architecture

### Database Layout (1 PostgreSQL instance, 3 schemas)

```
customers_source (DB)
├── public              → source: customer table (30M rows, read-only)
├── behavior_assessment → target: customer_rating, batch_error_log
└── batch_metadata      → Spring Batch metadata tables (auto-created)
```

### DataSource Configuration (`DataSourceConfig.java`)

| Bean | Annotation | Schema | Role |
|---|---|---|---|
| `sourceDataSource` | — | `public` | Read-only source |
| `targetDataSource` | `@Primary` | `behavior_assessment` | Write destination |
| `batchMetadataDataSource` | `@BatchDataSource` | `batch_metadata` | Spring Batch `JobRepository` |

`@Primary` resolves to `targetDataSource`. Always use `@Qualifier("sourceDataSource")` or `@Qualifier("targetDataSource")` explicitly when injecting — never rely on `@Primary` for source reads.

`table-prefix` is not needed — `currentSchema=batch_metadata` in the JDBC URL is sufficient.

### Chosen Architecture: Variant A — Single Pod, Partitioned Step

One Spring Batch pod with a `PartitionedStep` (manager + worker threads). Target deployment: OpenShift CronJob (`0 2 * * *`, `backoffLimit: 3`).

```
managerStep (single thread)
  ↓ rangePartitioner: splits MIN(id)..MAX(id) into gridSize=16 ranges
workerStep × 16 (ThreadPoolTaskExecutor, coreSize=8, maxSize=16)
  ↓ JdbcPagingItemReader  — reads from sourceDataSource (chunk/pageSize=500)
  ↓ ItemProcessor         — calculates reliability score
  ↓ JdbcBatchItemWriter   — writes to targetDataSource with ON CONFLICT DO NOTHING
```

- Reader uses `@StepScope` + `@Value("#{stepExecutionContext['startId']}")` to receive partition bounds.
- Writer uses `ON CONFLICT (migration_id, batch_run_date) DO NOTHING` for idempotency on pod restarts.
- `faultTolerant()`: retry 3× on `TransientDataAccessException`, skip up to 1000 `DataIntegrityViolationException`s.
- Skipped records go to `ErrorProtocolListener` → `behavior_assessment.batch_error_log`.

**Variant B** (Kafka + KEDA + Argo, N pods) is documented in `batch-processing-plan.md` but only relevant if Variant A is too slow (< 5 min target). The migration path is minimal: Reader/Processor/Writer are identical; only the orchestration layer changes.

### DTOs

```java
record CustomerSource(long id, String customerNumber, String firstName, String lastName,
    LocalDate dateOfBirth, short age, String email, String phone, String countryCode) {}

record CustomerRating(long migrationId, String customerNumber, String firstName, String lastName,
    LocalDate dateOfBirth, short age, String email, String phone, String countryCode, short reliability) {}
```

`street`, `city`, `postal_code`, `created_at`, and `reliability` from the source are **not** read. The processor calculates `reliability` fresh.

### Production Tuning Rules

- **Chunk size = page size**: keep both at the same value (currently 500) to avoid extra DB round-trips.
- **Pool size**: `maximum-pool-size` ≈ number of worker threads + 2 overhead; never exceed DB connection limits.
- **Graceful shutdown**: set `spring.lifecycle.timeout-per-shutdown-phase=30s` so in-flight chunks complete before pod termination.
- **JVM**: `-XX:MaxRAMPercentage=75 -XX:+UseG1GC` in container.
- **gridSize vs threads**: 16 partitions / 8 threads → each thread processes 2 partitions sequentially; more partitions = finer restart granularity.

### Observability

Actuator exposes `/actuator/health`, `/actuator/prometheus`, `/actuator/info`. Metrics tagged `application: rating-batch`.

## Testing Conventions

- **Tests MUST be written alongside every code change** — no "add tests later".
- Unit tests: no Spring context, JUnit 5 + Mockito (`@ExtendWith(MockitoExtension.class)`).
- Integration tests: use **Testcontainers** — no external PostgreSQL needed, only Docker must be running.
  - All integration tests extend `AbstractPostgresIntegrationTest` (shared base class).
  - The base class starts one static `postgres:17` container, configures all 3 datasources, disables job auto-run.
  - Schemas + 5 test rows seeded from `src/test/resources/init-test-db.sql`.
  - Tagged `@Tag("integration")` (inherited from base class — do not add again on subclasses).
- Command to run unit tests only (fast, no Docker): `./mvnw test -DexcludedGroups=integration`
- Before refactoring: read existing tests first, then change code.
- `calculateReliability` and `buildPartitions` are package-private statics — keep them directly testable without Spring.
- `ErrorProtocolListener` has a package-private constructor `(JdbcTemplate, long)` for unit tests — do not remove it.
