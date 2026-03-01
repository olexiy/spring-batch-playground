# High-Throughput Batch Processing: 50M+ Records

---

## Fortschritt & Status

| Schritt | Status | Datum | Notizen |
|---|---|---|---|
| Entscheidung: Variante A | ✅ Erledigt | 01.03.2026 | Ein Pod, Partitioned Step |
| PostgreSQL (Docker) | ✅ Erledigt | 01.03.2026 | `postgres:17`, Port 5432, DB `customers_source` |
| Quelltabelle `customer` | ✅ Erledigt | 01.03.2026 | Schema `public`, 14 Spalten, 10M Datensätze |
| Zielschema `behavior_assessment` | ✅ Erledigt | 01.03.2026 | Tabelle `customer_rating` mit `batch_run_date` |
| Spring Boot Projekt (start.spring.io) | ✅ Erledigt | 01.03.2026 | Boot **4.0.3**, Java 21, Group `de.olexiy` |
| DataSource-Konfiguration | ✅ Erledigt | 01.03.2026 | 3 DataSources: source, target, batchMetadata (siehe A.3) |
| Schema `batch_metadata` | ✅ Erledigt | 01.03.2026 | Automatisch durch `initialize-schema: always` erstellt |
| Test-Job (Tasklet) | ✅ Erledigt | 01.03.2026 | Spring Batch Metatabellen verifiziert |
| Partitioner + Job-Config | ✅ Erledigt | 01.03.2026 | `CustomerRatingJobConfig`: truncateStep → managerStep (16 Partitionen, 8 Threads) |
| Reader / Processor / Writer | ✅ Erledigt | 01.03.2026 | `CustomerSource`/`CustomerRating` Records, Alter-basierter Algorithmus, `ON CONFLICT DO NOTHING` |
| `PerformanceListener` | ✅ Erledigt | 01.03.2026 | Schreibt `performance-log.md` nach jedem Lauf (Job-Summary + Partitions-Breakdown) |
| Erster Testlauf | ✅ Erledigt | 01.03.2026 | 10M Records in 68s = ~147.000 rec/s, 0 Fehler, alle Partitionen gleichmäßig |
| `batch_error_log` Tabelle | ✅ Erledigt | 01.03.2026 | `V2__create_batch_error_log.sql` via Flyway, inkl. 2 Indizes |
| Fehlerprotokoll (SkipListener) | ✅ Erledigt | 01.03.2026 | `ErrorProtocolListener` + `.faultTolerant()` + retry/skip konfiguriert |
| Performance-Test (30M+) | ✅ Erledigt | 01.03.2026 | 30M Records in 3m44s = ~134.000 rec/s (4 Threads, 16 Partitionen) |
| k3s CronJob Deployment | ⬜ Offen | | CronJob YAML (`0 2 * * *`, `backoffLimit: 3`), ConfigMap, Resource-Limits (lokal k3s, Ziel: OpenShift) |
| Monitoring: Prometheus + Grafana | ⬜ Offen | | Prometheus scrapet `/actuator/prometheus`; Grafana-Dashboard: Durchsatz, Dauer, Skip-Rate, Pool-Metriken |
| 50M Performance-Test | ⬜ Offen | | Ziel: 50M+ Records, Baseline messen, ggf. Thread-Tuning (4 vs 8 core-threads) |

### Nächster Schritt

**k3s CronJob Deployment** (lokal, analog zu OpenShift):

1. **`Dockerfile`** anpassen: JVM-Flags (`-XX:MaxRAMPercentage=75 -XX:+UseG1GC`), non-root User
2. **`cronjob.yaml`**: `schedule: "0 2 * * *"`, `backoffLimit: 3`, `restartPolicy: OnFailure`
3. **`configmap.yaml`**: externalisierte `batch.*`-Properties (core-threads, grid-size, chunk-size)
4. **Resource-Limits**: `requests/limits` für CPU und Memory basierend auf 30M-Baseline

**Monitoring: Prometheus + Grafana** (nächster Block):

1. **Prometheus** in k3s deployen (oder lokal via Docker Compose), `scrape_config` für `/actuator/prometheus`
2. **Grafana** deployen, Prometheus als Datasource
3. **Dashboard-Panels**:
   - Durchsatz (`batch_throughput`) — Gauge/Graph
   - Job-Dauer (`batch_last_job_duration_seconds`) — Stat
   - Skip-Rate (`batch_skip_total`) — Counter/Graph
   - HikariCP-Pool: `hikaricp_connections_active`, `hikaricp_connections_pending` — pro Pool
   - Spring Batch Job-Status (`spring_batch_job_*`) — aus Micrometer-Autokonfiguration
4. **Alerts** (optional): Schwellenwerte für Durchsatz < X rec/s oder Skip > Y

**50M-Test**: nach Deployment + Monitoring — Daten generieren, messen, ggf. core-threads auf 8 setzen

---

## Versionsmatrix — Kompatibilitätseinschränkungen prüfen

| Komponente | Version | Abhängigkeit |
|---|---|---|
| Java | **21** | Spring Boot 4 Baseline (17+, 21 empfohlen) |
| Spring Boot | **4.0.3** | Spring Framework 7.0.5 |
| Spring Batch | 6.0.2 | Wird durch Boot 4 BOM verwaltet |
| Spring Kafka | 4.0.x | Nur Variante B — wird durch Boot 4 BOM verwaltet |
| Micrometer | 1.16.x | Wird durch Boot 4 BOM verwaltet |
| HikariCP | 7.0.2 | Wird durch Boot 4 BOM verwaltet |
| Apache Kafka | 3.7+ | Nur Variante B — kompatibel mit Spring Kafka 4.0 |
| KEDA | 2.14+ | Nur Variante B — erfordert Kubernetes ≥1.27 |
| Argo Workflows | 3.5+ | Nur Variante B — erfordert Kubernetes ≥1.27 |
| OpenShift | 4.14+ | Kubernetes 1.27 Basis |

> **Achtung:** `@EnableBatchProcessing` wird in Spring Boot 4 **nicht empfohlen** — Boot verwaltet die Batch-Infrastruktur automatisch.
> `JobBuilderFactory` / `StepBuilderFactory` wurden in Spring Batch 6 **vollständig entfernt**.
> `spring-boot-starter-batch-jdbc` muss **explizit** hinzugefügt werden für DB-basierte Metadaten (Boot 4.x Breaking Change).

> **Boot 4.x Breaking Changes:**
> - `spring-boot-starter-batch` speichert Metadaten **nur im Speicher** (Map-based). Für DB-basierte Metadaten ist `spring-boot-starter-batch-jdbc` **zwingend erforderlich**.
> - `spring.batch.jdbc.*` Properties existieren **nur** wenn `spring-boot-starter-batch-jdbc` als Dependency vorhanden ist.
> - Bei benutzerdefinierten DataSource-Prefixen (z.B. `spring.datasource.source.*`) muss **`jdbc-url`** statt `url` verwendet werden (HikariCP).
> - `isolation-level-for-create` akzeptiert **`READ_COMMITTED`**, nicht `ISOLATION_READ_COMMITTED`.

---

## Entscheidungsbaum — Welche Variante?

```
Ist die Transformation komplex (Geschäftslogik, externe APIs, Validierung)?
├── Nein → SQL / dbt / COPY Pipeline. Kein Java nötig.
└── Ja →
    Ist die Ausführungszeit kritisch (< 5 Min)?
    ├── Nein → VARIANTE A: Ein Pod + CronJob (empfohlen)
    └── Ja →
        Kommen Daten kontinuierlich (Streaming)?
        ├── Nein → VARIANTE A mit mehr Threads, oder Argo fan-out
        └── Ja → VARIANTE B: Kafka + KEDA + Argo
```

| Kriterium | Variante A | Variante B |
|---|---|---|
| **Ansatz** | Ein Pod, Partitioned Step, 8–16 Threads | Kafka + KEDA + Argo, N Pods |
| **Infrastruktur** | OpenShift CronJob | Kafka-Cluster, KEDA, Argo Workflows |
| **Verarbeitungszeit (50M)** | 10–30 Min | 1–5 Min |
| **Komplexität** | Niedrig — ein JAR, ein Pod | Hoch — 5+ Technologien |
| **Fehlerbehandlung** | Spring Batch Checkpoint + Restart | Kafka DLQ + Pod Retry |
| **Audit/Protokoll** | Spring Batch JobRepository + Error-Tabelle | Kafka Offset + Grafana |
| **Wartung nachts um 3** | Junior schafft es | Senior nötig |
| **Empfehlung** | ✅ Start hier | Nur wenn Variante A nicht reicht |

---

# VARIANTE A: OpenShift CronJob — Ein Pod (empfohlen)

## Architekturübersicht

```
OpenShift CronJob (Zeitplan: 0 2 * * *)
    │
    ▼
┌───────────────────────────────────────────────┐
│  Ein Pod — Spring Batch mit Partitioned Step  │
│                                               │
│  Manager (Hauptthread):                       │
│  - COUNT(*) / MIN(id) / MAX(id) aus DB1       │
│  - Teilt in N Partitionen nach ID-Range       │
│  - Verteilt an Worker-Threads                 │
│                                               │
│  Worker-Threads (8–16 parallel):              │
│  - Jeder liest seinen ID-Bereich aus DB1      │
│  - Transformiert                              │
│  - Schreibt in DB2                            │
│  - Spring Batch protokolliert jeden Schritt   │
│                                               │
│  Bei Fehler:                                  │
│  - retry 3× → dann skip                      │
│  - SkipListener → batch_error_log Tabelle     │
│  - Spring Batch Metatabellen → voller Audit   │
│                                               │
│  Bei Pod-Absturz:                             │
│  - OpenShift startet Pod neu (backoffLimit)   │
│  - Spring Batch setzt ab Checkpoint fort      │
└───────────────────────────────────────────────┘
```

### A.1: Projektabhängigkeiten (Maven)

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>4.0.3</version>
</parent>

<dependencies>
    <!-- Batch-Verarbeitung (Metadaten im Speicher) -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-batch</artifactId>
    </dependency>
    <!-- Batch-Metadaten in DB (ZWINGEND für DB-basiertes JobRepository!) -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-batch-jdbc</artifactId>
    </dependency>
    <!-- JDBC für JdbcTemplate und DataSource -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-jdbc</artifactId>
    </dependency>
    <!-- PostgreSQL Driver -->
    <dependency>
        <groupId>org.postgresql</groupId>
        <artifactId>postgresql</artifactId>
        <scope>runtime</scope>
    </dependency>
    <!-- Prometheus-Metriken über Actuator -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-actuator</artifactId>
    </dependency>
    <dependency>
        <groupId>io.micrometer</groupId>
        <artifactId>micrometer-registry-prometheus</artifactId>
    </dependency>
    <!-- Kein Kafka, kein KEDA, kein Argo nötig -->
</dependencies>
```

> **Hinweis:** `spring-boot-starter-data-jdbc` ist **nicht** nötig — es bringt Spring Data JDBC (Repositories, Aggregat-Mapping) mit, was hier unnötig ist. `spring-boot-starter-jdbc` reicht für JdbcTemplate.

### A.2: Datenbankschema — Quelle und Ziel

#### Quelltabelle (Schema: `public`)

```sql
-- Bereits erstellt im Docker-Container postgres-test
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

#### Zieltabelle (Schema: `behavior_assessment`)

```sql
CREATE SCHEMA IF NOT EXISTS behavior_assessment;

CREATE TABLE behavior_assessment.customer_rating (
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
    reliability     SMALLINT,                       -- berechnet im Batch-Processor
    processed_at    TIMESTAMP    NOT NULL DEFAULT now(),

    CONSTRAINT uq_migration_per_run UNIQUE (migration_id, batch_run_date)
);
```

> **Hinweis:** `reliability` aus der Quelle wird **ignoriert** — der Batch-Processor berechnet den Wert neu.
> `street`, `city`, `postal_code`, `created_at` aus der Quelle werden **nicht migriert**.
> `batch_run_date` ermöglicht tägliche Neuberechnung + Idempotenz via `ON CONFLICT`.

#### Fehlerprotokoll (Schema: `behavior_assessment`)

```sql
CREATE TABLE behavior_assessment.batch_error_log (
    id            BIGSERIAL PRIMARY KEY,
    record_id     BIGINT,
    phase         VARCHAR(20),    -- READ, PROCESS, WRITE
    error_class   VARCHAR(200),
    error_message TEXT,
    occurred_at   TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_error_log_date ON behavior_assessment.batch_error_log (occurred_at);
CREATE INDEX idx_error_log_phase ON behavior_assessment.batch_error_log (phase);
```

#### Batch-Metadaten (Schema: `batch_metadata`)

```sql
CREATE SCHEMA IF NOT EXISTS batch_metadata;
-- Tabellen werden automatisch durch Spring Batch erstellt (initialize-schema: always)
-- BATCH_JOB_INSTANCE, BATCH_JOB_EXECUTION, BATCH_JOB_EXECUTION_PARAMS,
-- BATCH_STEP_EXECUTION, BATCH_STEP_EXECUTION_CONTEXT, BATCH_JOB_EXECUTION_CONTEXT
-- + Sequenzen: BATCH_STEP_EXECUTION_SEQ, BATCH_JOB_EXECUTION_SEQ, BATCH_JOB_SEQ
```

### A.3: Triple-DataSource-Konfiguration

> **Architekturentscheidung:** 3 DataSources, 3 Schemas, 1 PostgreSQL-Instanz.
> Spring Batch Metadaten werden sauber von Geschäftslogik getrennt.

```yaml
# application.yml — Docker-Entwicklungsumgebung
spring:
  datasource:
    source:
      jdbc-url: jdbc:postgresql://localhost:5432/customers_source?currentSchema=public
      username: postgres
      password: postgres
      hikari:
        maximum-pool-size: 20
        read-only: true
        pool-name: source-pool
    target:
      jdbc-url: jdbc:postgresql://localhost:5432/customers_source?currentSchema=behavior_assessment
      username: postgres
      password: postgres
      hikari:
        maximum-pool-size: 20
        pool-name: target-pool
    batch-metadata:
      jdbc-url: jdbc:postgresql://localhost:5432/customers_source?currentSchema=batch_metadata
      username: postgres
      password: postgres
      hikari:
        maximum-pool-size: 5
        pool-name: batch-metadata-pool
  batch:
    jdbc:
      isolation-level-for-create: READ_COMMITTED
      initialize-schema: always

management:
  endpoints:
    web:
      exposure:
        include: health,prometheus,info
  metrics:
    tags:
      application: rating-batch
```

> **Wichtig — HikariCP mit Custom-Prefix:** Bei eigenen DataSource-Prefixen (nicht `spring.datasource.*`)
> muss `jdbc-url` statt `url` verwendet werden. HikariCP erkennt `url` nur über Boot-Autokonfiguration.

> **Wichtig — isolation-level-for-create:** Wert ist `READ_COMMITTED` (ohne `ISOLATION_`-Prefix).

```java
// Konfiguration der drei Datenquellen
@Configuration
public class DataSourceConfig {

    @Bean
    @ConfigurationProperties("spring.datasource.source")
    public DataSource sourceDataSource() {
        return DataSourceBuilder.create().build();
    }

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource.target")
    public DataSource targetDataSource() {
        return DataSourceBuilder.create().build();
    }

    @Bean
    @BatchDataSource
    @ConfigurationProperties("spring.datasource.batch-metadata")
    public DataSource batchMetadataDataSource() {
        return DataSourceBuilder.create().build();
    }
}
```

> **@Primary** auf `targetDataSource` → Standard-DataSource für JdbcTemplate und TransactionManager.
> **@BatchDataSource** auf `batchMetadataDataSource` → Spring Batch nutzt diese DS für Metatabellen.
> `table-prefix` ist **NICHT nötig** — `currentSchema=batch_metadata` reicht aus.

| DataSource | Schema | Zweck | Pool |
|---|---|---|---|
| `sourceDataSource` | `public` | Quelldaten lesen | 20 (read-only) |
| `targetDataSource` | `behavior_assessment` | Ergebnisse + Fehlerlog schreiben | 20 |
| `batchMetadataDataSource` | `batch_metadata` | Spring Batch JobRepository | 5 |

**Voraussetzung — Schemas erstellen:**
```sql
CREATE SCHEMA IF NOT EXISTS behavior_assessment;
CREATE SCHEMA IF NOT EXISTS batch_metadata;
-- Spring Batch erstellt seine Tabellen automatisch (initialize-schema: always)
```

### A.4: Partitioned Job — Manager + Worker-Threads

```java
// Vollständige Job-Konfiguration — ein Pod, mehrere Threads
// KEIN @EnableBatchProcessing — Spring Boot verwaltet die Infrastruktur
@Configuration
public class PartitionedJobConfig {

    private final DataSource source;
    private final DataSource target;

    public PartitionedJobConfig(
            @Qualifier("sourceDataSource") DataSource source,
            @Qualifier("targetDataSource") DataSource target) {
        this.source = source;
        this.target = target;
    }

    // --- Partitioner: teilt den gesamten ID-Bereich in N Teile ---
    @Bean
    public Partitioner rangePartitioner() {
        return gridSize -> {
            var jdbc = new JdbcTemplate(source);
            long min = jdbc.queryForObject(
                "SELECT MIN(id) FROM customer", Long.class);
            long max = jdbc.queryForObject(
                "SELECT MAX(id) FROM customer", Long.class);

            long range = (max - min) / gridSize + 1;
            Map<String, ExecutionContext> partitions = new HashMap<>();

            for (int i = 0; i < gridSize; i++) {
                var ctx = new ExecutionContext();
                ctx.putLong("startId", min + (i * range));
                ctx.putLong("endId", Math.min(min + ((i + 1) * range) - 1, max));
                partitions.put("partition-" + i, ctx);
            }

            log.info("Erstellt: {} Partitionen für IDs {}-{}",
                     gridSize, min, max);
            return partitions;
        };
    }

    // --- Job ---
    @Bean
    public Job batchProcessingJob(JobRepository repo, Step managerStep) {
        return new JobBuilder("customerRatingJob", repo)
                .start(managerStep)
                .listener(jobCompletionListener())
                .build();
    }

    // --- Manager Step: verteilt Arbeit an Worker-Threads ---
    @Bean
    public Step managerStep(
            JobRepository repo,
            Step workerStep,
            Partitioner rangePartitioner) {

        return new StepBuilder("managerStep", repo)
                .partitioner("workerStep", rangePartitioner)
                .step(workerStep)
                .gridSize(16)                         // 16 Partitionen
                .taskExecutor(batchTaskExecutor())
                .build();
    }

    @Bean
    public TaskExecutor batchTaskExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);                  // 8 parallele Threads
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(0);                 // Keine Warteschlange
        executor.setThreadNamePrefix("batch-worker-");
        return executor;
    }

    // --- Worker Step: liest/verarbeitet/schreibt einen Chunk ---
    @Bean
    public Step workerStep(
            JobRepository repo,
            PlatformTransactionManager tx) {
        return new StepBuilder("workerStep", repo)
                .<CustomerSource, CustomerRating>chunk(500, tx)
                .reader(reader(null, null))
                .processor(processor())
                .writer(writer())
                .faultTolerant()
                .retryLimit(3)
                .retry(TransientDataAccessException.class)
                .skipLimit(1000)
                .skip(DataIntegrityViolationException.class)
                .listener(skipListener())             // Fehlerprotokollierung
                .build();
    }

    // --- Reader: @StepScope → erhält Partitionsparameter ---
    @Bean
    @StepScope
    public JdbcPagingItemReader<CustomerSource> reader(
            @Value("#{stepExecutionContext['startId']}") Long startId,
            @Value("#{stepExecutionContext['endId']}") Long endId) {

        return new JdbcPagingItemReaderBuilder<CustomerSource>()
                .name("customerReader")
                .dataSource(source)
                .selectClause("""
                    SELECT id, customer_number, first_name, last_name,
                           date_of_birth, age, email, phone, country_code
                    """)
                .fromClause("FROM customer")
                .whereClause("WHERE id >= :startId AND id <= :endId")
                .sortKeys(Map.of("id", Order.ASCENDING))
                .parameterValues(Map.of("startId", startId, "endId", endId))
                .pageSize(500)
                .rowMapper((rs, n) -> new CustomerSource(
                    rs.getLong("id"),
                    rs.getString("customer_number"),
                    rs.getString("first_name"),
                    rs.getString("last_name"),
                    rs.getDate("date_of_birth").toLocalDate(),
                    rs.getShort("age"),
                    rs.getString("email"),
                    rs.getString("phone"),
                    rs.getString("country_code")))
                .build();
    }

    // --- Processor: Geschäftslogik — Reliability berechnen ---
    @Bean
    public ItemProcessor<CustomerSource, CustomerRating> processor() {
        return source -> {
            // TODO: Reliability-Berechnung implementieren
            short reliability = calculateReliability(source);
            return new CustomerRating(
                    source.id(),               // → migration_id
                    source.customerNumber(),
                    source.firstName(),
                    source.lastName(),
                    source.dateOfBirth(),
                    source.age(),
                    source.email(),
                    source.phone(),
                    source.countryCode(),
                    reliability);
        };
    }

    // --- Writer: schreibt in behavior_assessment.customer_rating ---
    @Bean
    public JdbcBatchItemWriter<CustomerRating> writer() {
        return new JdbcBatchItemWriterBuilder<CustomerRating>()
                .dataSource(target)
                .sql("""
                    INSERT INTO behavior_assessment.customer_rating
                        (migration_id, batch_run_date, customer_number,
                         first_name, last_name, date_of_birth, age,
                         email, phone, country_code, reliability)
                    VALUES
                        (:migrationId, CURRENT_DATE, :customerNumber,
                         :firstName, :lastName, :dateOfBirth, :age,
                         :email, :phone, :countryCode, :reliability)
                    ON CONFLICT (migration_id, batch_run_date) DO NOTHING
                    """)
                .beanMapped()
                .build();
    }

    // --- JobCompletionListener: Zusammenfassung am Ende ---
    @Bean
    public JobExecutionListener jobCompletionListener() {
        return new JobExecutionListener() {
            @Override
            public void afterJob(JobExecution exec) {
                long read = exec.getStepExecutions().stream()
                        .mapToLong(StepExecution::getReadCount).sum();
                long written = exec.getStepExecutions().stream()
                        .mapToLong(StepExecution::getWriteCount).sum();
                long skipped = exec.getStepExecutions().stream()
                        .mapToLong(StepExecution::getSkipCount).sum();

                log.info("Job abgeschlossen: Status={}, gelesen={}, " +
                         "geschrieben={}, übersprungen={}",
                         exec.getExitStatus().getExitCode(),
                         read, written, skipped);
            }
        };
    }
}
```

#### DTOs — Quell- und Zielmodell

```java
// Quelldatensatz — wird aus customer-Tabelle gelesen
// Adressfelder (street, city, postal_code) und reliability werden NICHT gelesen
public record CustomerSource(
    long id,
    String customerNumber,
    String firstName,
    String lastName,
    LocalDate dateOfBirth,
    short age,
    String email,
    String phone,
    String countryCode
) {}

// Zieldatensatz — wird in behavior_assessment.customer_rating geschrieben
public record CustomerRating(
    long migrationId,        // customer.id aus Quelle
    String customerNumber,
    String firstName,
    String lastName,
    LocalDate dateOfBirth,
    short age,
    String email,
    String phone,
    String countryCode,
    short reliability        // berechnet im Processor
) {}
```

### A.5: Fehlerprotokoll — SkipListener

```java
// Jeder übersprungene oder fehlgeschlagene Datensatz wird protokolliert
@Component
public class ErrorProtocolListener implements SkipListener<CustomerSource, CustomerRating> {

    private final JdbcTemplate errorLog;

    public ErrorProtocolListener(@Qualifier("targetDataSource") DataSource target) {
        this.errorLog = new JdbcTemplate(target);
    }

    @Override
    public void onSkipInRead(Throwable t) {
        logError(null, "READ", t);
    }

    @Override
    public void onSkipInProcess(CustomerSource item, Throwable t) {
        logError(item.id(), "PROCESS", t);
    }

    @Override
    public void onSkipInWrite(CustomerRating item, Throwable t) {
        logError(item.migrationId(), "WRITE", t);
    }

    private void logError(Long recordId, String phase, Throwable t) {
        errorLog.update("""
            INSERT INTO behavior_assessment.batch_error_log
            (record_id, phase, error_class, error_message, occurred_at)
            VALUES (?, ?, ?, ?, NOW())
            """,
            recordId, phase,
            t.getClass().getSimpleName(),
            StringUtils.truncate(t.getMessage(), 2000));
    }
}
```

### A.6: Auditabfragen — Was ist passiert?

Spring Batch JobRepository zeichnet automatisch alles auf:

```sql
-- Zusammenfassung des letzten Laufs
SELECT se.step_name,
       se.read_count   AS gelesen,
       se.write_count  AS geschrieben,
       se.skip_count   AS uebersprungen,
       se.rollback_count AS rollbacks,
       se.exit_code,
       se.start_time,
       se.end_time,
       EXTRACT(EPOCH FROM (se.end_time - se.start_time)) AS dauer_sek
FROM batch_step_execution se
JOIN batch_job_execution je ON je.job_execution_id = se.job_execution_id
WHERE je.job_instance_id = (
    SELECT MAX(job_instance_id) FROM batch_job_instance
    WHERE job_name = 'customerRatingJob'
)
ORDER BY se.step_name;

-- Fehlerdetails
SELECT phase, error_class, COUNT(*) AS anzahl,
       MIN(occurred_at) AS erster_fehler,
       MAX(occurred_at) AS letzter_fehler
FROM behavior_assessment.batch_error_log
WHERE occurred_at >= CURRENT_DATE
GROUP BY phase, error_class
ORDER BY anzahl DESC;

-- Validierung: Quelle vs. Ziel
SELECT
    (SELECT COUNT(*) FROM customer) AS quelle,
    (SELECT COUNT(*) FROM behavior_assessment.customer_rating
     WHERE batch_run_date = CURRENT_DATE) AS ziel;

-- Fehlgeschlagene Datensatz-IDs → für erneute Verarbeitung
SELECT record_id FROM behavior_assessment.batch_error_log
WHERE occurred_at >= CURRENT_DATE AND phase = 'WRITE';
```

### A.7: Neustart nach Absturz

Spring Batch setzt automatisch ab dem letzten Checkpoint fort:

```java
// Partitionen 1–6:  COMPLETED → werden übersprungen
// Partition 7:      FAILED → startet ab letztem Commit-Point neu
// Partitionen 8–16: STARTED → laufen normal weiter

// Einfach denselben Job nochmal starten — Spring Batch erkennt den Zustand
// OpenShift CronJob mit backoffLimit: 3 macht das automatisch
```

### A.8: OpenShift CronJob

```yaml
# openshift-cronjob.yaml
apiVersion: batch/v1
kind: CronJob
metadata:
  name: batch-processing
  namespace: batch-project
spec:
  schedule: "0 2 * * *"              # Jede Nacht um 02:00
  concurrencyPolicy: Forbid          # Nicht starten wenn vorheriger noch läuft
  successfulJobsHistoryLimit: 5
  failedJobsHistoryLimit: 10
  jobTemplate:
    spec:
      backoffLimit: 3                 # OpenShift startet bis zu 3× neu
      activeDeadlineSeconds: 7200     # Timeout: 2 Stunden
      template:
        spec:
          containers:
            - name: batch
              image: image-registry.openshift-image-registry.svc:5000/\
                     batch-project/batch-processor:latest
              resources:
                requests:
                  cpu: "4"
                  memory: "8Gi"
                limits:
                  cpu: "8"
                  memory: "12Gi"
              env:
                - name: JAVA_OPTS
                  value: "-XX:MaxRAMPercentage=75 -XX:+UseG1GC"
              envFrom:
                - secretRef:
                    name: db-credentials
          restartPolicy: OnFailure
```

### A.9: Produktionshinweise (Variante A)

1. **Connection Pool:** HikariCP `maximum-pool-size` = Anzahl Worker-Threads + 2 Overhead. Nicht höher als DB-Limits.
2. **Chunk = Page Size:** `chunk(500)` mit `pageSize(500)` — gleiche Werte vermeiden unnötige DB-Roundtrips.
3. **JVM-Tuning:** `-XX:MaxRAMPercentage=75` im Container, G1GC für gleichmäßige Pausen.
4. **Graceful Shutdown:** `spring.lifecycle.timeout-per-shutdown-phase=30s` damit laufende Chunks abgeschlossen werden.
5. **gridSize anpassen:** 16 Partitionen bei 8 Threads → jeder Thread verarbeitet 2 Partitionen nacheinander. Mehr Partitionen = feinere Restart-Granularität.
6. **Idempotenz:** `ON CONFLICT` im Writer sichert Wiederholbarkeit bei Pod-Neustarts.
7. **Monitoring:** Actuator `/actuator/prometheus` Endpunkt für Prometheus-Scraping. Pod-Annotation `prometheus.io/scrape: "true"` nicht vergessen.
8. **activeDeadlineSeconds:** Sicherheitsnetz — wenn etwas hängt, bricht OpenShift nach 2h ab.

---

---

# VARIANTE B: Kafka + KEDA + Argo (nur wenn Variante A nicht reicht)

> **Wann Variante B?**
> - Verarbeitungszeit muss < 5 Minuten sein
> - Daten kommen kontinuierlich (Stream statt Batch)
> - Horizontale Skalierung über mehrere Pods erforderlich
> - Kafka-Infrastruktur ist bereits vorhanden

## Architekturübersicht

```
┌─────────────────────────────────────────────────────────────────────┐
│                        ARGO WORKFLOW DAG                            │
│                                                                     │
│  [inspect-db] → [publish-job-orders] → [wait-for-completion] → [verify] │
│       │                │                        │                   │
│  COUNT(*)         REST /partition          kafka-lag == 0?          │
│  aus DB1          ↓                             ↑                   │
│              Kafka Producer                     │                   │
│              50.000 Nachrichten                  │                   │
│                    ↓                             │                   │
│         ┌──── Kafka Topic ────┐                  │                   │
│         │  batch-job-orders   │                  │                   │
│         └─────────┬───────────┘                  │                   │
│                   │                              │                   │
│              KEDA ScaledObject                   │                   │
│              lagThreshold: 1                     │                   │
│              min: 0 → max: 50                    │                   │
│                   ↓                              │                   │
│         ┌─── Spring Batch Pods ──┐               │                   │
│         │  Pod 1: ID 1-1000      │───────────────┘                   │
│         │  Pod 2: ID 1001-2000   │  Jeder Pod:                      │
│         │  Pod 3: ID 2001-3000   │  - liest 1000 aus DB1            │
│         │  ...                   │  - verarbeitet                    │
│         │  Pod N: ID X-50M       │  - schreibt in DB2               │
│         └────────────────────────┘  - committed Kafka-Offset        │
│                                                                     │
│  Queue leer → KEDA skaliert auf 0 → Argo erkennt Abschluss        │
└─────────────────────────────────────────────────────────────────────┘
```

### B.1: Zusätzliche Abhängigkeiten (ergänzend zu Variante A)

```xml
<dependencies>
    <!-- Alles aus Variante A, plus: -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-kafka</artifactId>
    </dependency>
</dependencies>
```

### B.2: Kafka-Konfiguration

```yaml
# application.yml — Ergänzung für Variante B
spring:
  kafka:
    bootstrap-servers: kafka-headless:9092
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.springframework.kafka.support.serializer.JsonSerializer
    consumer:
      group-id: batch-processor
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.springframework.kafka.support.serializer.JsonDeserializer
      properties:
        spring.json.trusted.packages: "com.example.batch.model"
        max.poll.records: 1
      auto-offset-reset: earliest
```

### B.3: Job-Aufträge partitionieren und an Kafka senden

```java
// Datenbank 1 inspizieren → Gesamtanzahl schätzen → Aufträge erzeugen
@Component
public class JobOrderProducer {

    private final JdbcTemplate sourceJdbc;
    private final KafkaTemplate<String, JobOrder> kafka;
    private final MeterRegistry metrics;

    public JobOrderProducer(
            @Qualifier("sourceDataSource") DataSource source,
            KafkaTemplate<String, JobOrder> kafka,
            MeterRegistry metrics) {
        this.sourceJdbc = new JdbcTemplate(source);
        this.kafka = kafka;
        this.metrics = metrics;
    }

    // Von Argo Workflow aufgerufen → erzeugt alle Kafka-Nachrichten
    public void partitionAndPublish() {
        Long totalRecords = sourceJdbc.queryForObject(
            "SELECT COUNT(*) FROM customer", Long.class);
        Long minId = sourceJdbc.queryForObject(
            "SELECT MIN(id) FROM customer", Long.class);
        Long maxId = sourceJdbc.queryForObject(
            "SELECT MAX(id) FROM customer", Long.class);

        int chunkSize = 1_000;
        int orderCount = 0;

        for (long start = minId; start <= maxId; start += chunkSize) {
            long end = Math.min(start + chunkSize - 1, maxId);
            JobOrder order = new JobOrder(start, end, chunkSize);
            kafka.send("batch-job-orders", String.valueOf(start), order);
            orderCount++;
        }

        metrics.counter("batch.orders.published").increment(orderCount);
        log.info("Veröffentlicht: {} Aufträge für {} Datensätze",
                 orderCount, totalRecords);
    }
}

// Einfaches DTO für Kafka
public record JobOrder(long startId, long endId, int chunkSize) {}
```

### B.4: Kafka Consumer → startet Spring Batch Job

```java
// Kafka-Nachricht empfangen → Spring Batch Job mit Parametern starten
@Component
public class JobOrderListener {

    private final JobLauncher jobLauncher;
    private final Job customerRatingJob;

    public JobOrderListener(JobLauncher jobLauncher, Job customerRatingJob) {
        this.jobLauncher = jobLauncher;
        this.customerRatingJob = customerRatingJob;
    }

    @KafkaListener(topics = "batch-job-orders", groupId = "batch-processor")
    public void onJobOrder(JobOrder order, Acknowledgment ack) {
        try {
            JobParameters params = new JobParametersBuilder()
                .addLong("startId", order.startId())
                .addLong("endId", order.endId())
                .addLong("timestamp", System.currentTimeMillis())
                .toJobParameters();

            jobLauncher.run(customerRatingJob, params);
            ack.acknowledge();
        } catch (Exception ex) {
            log.error("Job fehlgeschlagen für Bereich {}-{}",
                      order.startId(), order.endId(), ex);
            throw ex; // → Dead Letter Topic
        }
    }
}
```

### B.5: Spring Batch Job — Reader / Processor / Writer

```java
// Job-Konfiguration für Variante B — ein Job pro Kafka-Nachricht
// Reader/Processor/Writer identisch zu Variante A, aber:
// - Parameter kommen aus JobParameters (Kafka), nicht aus stepExecutionContext
// - Kein Partitioner nötig — Kafka übernimmt die Verteilung
@Configuration
public class KafkaBatchJobConfig {

    private final DataSource source;
    private final DataSource target;

    public KafkaBatchJobConfig(
            @Qualifier("sourceDataSource") DataSource source,
            @Qualifier("targetDataSource") DataSource target) {
        this.source = source;
        this.target = target;
    }

    @Bean
    public Job batchProcessingJob(JobRepository repo, Step processStep) {
        return new JobBuilder("customerRatingJob", repo)
                .start(processStep)
                .build();
    }

    @Bean
    public Step processStep(JobRepository repo, PlatformTransactionManager tx) {
        return new StepBuilder("processStep", repo)
                .<CustomerSource, CustomerRating>chunk(250, tx)
                .reader(reader(null, null))
                .processor(processor())
                .writer(writer())
                .faultTolerant()
                .retryLimit(3)
                .retry(TransientDataAccessException.class)
                .skipLimit(100)
                .skip(DataIntegrityViolationException.class)
                .listener(skipListener())
                .build();
    }

    // Parameter aus JobParameters statt stepExecutionContext
    @Bean
    @StepScope
    public JdbcPagingItemReader<CustomerSource> reader(
            @Value("#{jobParameters['startId']}") Long startId,
            @Value("#{jobParameters['endId']}") Long endId) {

        return new JdbcPagingItemReaderBuilder<CustomerSource>()
                .name("customerReader")
                .dataSource(source)
                .selectClause("""
                    SELECT id, customer_number, first_name, last_name,
                           date_of_birth, age, email, phone, country_code
                    """)
                .fromClause("FROM customer")
                .whereClause("WHERE id >= :startId AND id <= :endId")
                .sortKeys(Map.of("id", Order.ASCENDING))
                .parameterValues(Map.of("startId", startId, "endId", endId))
                .pageSize(250)
                .rowMapper((rs, n) -> new CustomerSource(
                    rs.getLong("id"),
                    rs.getString("customer_number"),
                    rs.getString("first_name"),
                    rs.getString("last_name"),
                    rs.getDate("date_of_birth").toLocalDate(),
                    rs.getShort("age"),
                    rs.getString("email"),
                    rs.getString("phone"),
                    rs.getString("country_code")))
                .build();
    }

    @Bean
    public ItemProcessor<CustomerSource, CustomerRating> processor() {
        return source -> new CustomerRating(
                source.id(), source.customerNumber(),
                source.firstName(), source.lastName(),
                source.dateOfBirth(), source.age(),
                source.email(), source.phone(),
                source.countryCode(),
                calculateReliability(source));
    }

    @Bean
    public JdbcBatchItemWriter<CustomerRating> writer() {
        return new JdbcBatchItemWriterBuilder<CustomerRating>()
                .dataSource(target)
                .sql("""
                    INSERT INTO behavior_assessment.customer_rating
                        (migration_id, batch_run_date, customer_number,
                         first_name, last_name, date_of_birth, age,
                         email, phone, country_code, reliability)
                    VALUES
                        (:migrationId, CURRENT_DATE, :customerNumber,
                         :firstName, :lastName, :dateOfBirth, :age,
                         :email, :phone, :countryCode, :reliability)
                    ON CONFLICT (migration_id, batch_run_date) DO NOTHING
                    """)
                .beanMapped()
                .build();
    }
}
```

### B.6: KEDA ScaledObject — Scale-to-Zero

```yaml
# keda-scaled-object.yaml
apiVersion: keda.sh/v1alpha1
kind: ScaledObject
metadata:
  name: batch-processor-scaler
  namespace: batch
spec:
  scaleTargetRef:
    name: batch-processor
  minReplicaCount: 0                # Scale-to-Zero wenn Queue leer
  maxReplicaCount: 50               # Max parallele Pods
  pollingInterval: 10
  cooldownPeriod: 300               # 5 Min warten vor Scale-Down auf 0
  triggers:
    - type: kafka
      metadata:
        bootstrapServers: kafka-headless.kafka.svc:9092
        consumerGroup: batch-processor
        topic: batch-job-orders
        lagThreshold: "1"
        offsetResetPolicy: earliest
        allowIdleConsumers: "false"
---
# Deployment für Batch-Processor Pods
apiVersion: apps/v1
kind: Deployment
metadata:
  name: batch-processor
  namespace: batch
spec:
  replicas: 0                       # KEDA steuert
  selector:
    matchLabels:
      app: batch-processor
  template:
    metadata:
      labels:
        app: batch-processor
      annotations:
        prometheus.io/scrape: "true"
        prometheus.io/port: "8080"
        prometheus.io/path: "/actuator/prometheus"
    spec:
      containers:
        - name: batch-processor
          image: image-registry.openshift-image-registry.svc:5000/\
                 batch-project/batch-processor:latest
          resources:
            requests:
              cpu: "500m"
              memory: "1Gi"
            limits:
              cpu: "2"
              memory: "4Gi"
          envFrom:
            - secretRef:
                name: db-credentials
          ports:
            - containerPort: 8080
          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: 8080
            initialDelaySeconds: 15
          livenessProbe:
            httpGet:
              path: /actuator/health/liveness
              port: 8080
            initialDelaySeconds: 30
```

### B.7: Argo Workflow DAG

```yaml
# argo-batch-workflow.yaml
apiVersion: argoproj.io/v1alpha1
kind: Workflow
metadata:
  generateName: batch-processing-50m-
  namespace: batch
spec:
  entrypoint: main
  serviceAccountName: argo-batch-sa
  arguments:
    parameters:
      - name: chunk-size
        value: "1000"

  templates:
    - name: main
      dag:
        tasks:
          - name: inspect-db
            template: estimate-record-count

          - name: publish-job-orders
            template: trigger-partitioning
            dependencies: [inspect-db]
            arguments:
              parameters:
                - name: total-records
                  value: "{{tasks.inspect-db.outputs.parameters.record-count}}"

          - name: wait-for-completion
            template: monitor-kafka-lag
            dependencies: [publish-job-orders]

          - name: verify-results
            template: validate-output
            dependencies: [wait-for-completion]

    - name: estimate-record-count
      container:
        image: registry.example.com/batch-tools:latest
        command: ["/bin/sh", "-c"]
        args:
          - |
            COUNT=$(psql "$DB1_URL" -t -c "SELECT COUNT(*) FROM customer")
            echo "Geschätzte Datensätze: $COUNT"
            echo $COUNT > /tmp/count.txt
        envFrom:
          - secretRef:
              name: db-credentials
      outputs:
        parameters:
          - name: record-count
            valueFrom:
              path: /tmp/count.txt

    - name: trigger-partitioning
      inputs:
        parameters:
          - name: total-records
      container:
        image: curlimages/curl:latest
        command: ["/bin/sh", "-c"]
        args:
          - |
            curl -X POST "http://batch-orchestrator.batch.svc:8080/api/partition" \
              -H "Content-Type: application/json" \
              -d '{"totalRecords": {{inputs.parameters.total-records}}, "chunkSize": {{workflow.parameters.chunk-size}}}'

    - name: monitor-kafka-lag
      container:
        image: registry.example.com/batch-tools:latest
        command: ["/bin/sh", "-c"]
        args:
          - |
            while true; do
              LAG=$(kafka-consumer-groups.sh \
                --bootstrap-server kafka-headless.kafka.svc:9092 \
                --group batch-processor \
                --describe 2>/dev/null \
                | awk 'NR>1 {sum+=$6} END {print sum+0}')
              echo "Aktueller Lag: $LAG"
              if [ "$LAG" -eq 0 ]; then
                echo "Alle Nachrichten verarbeitet"
                break
              fi
              sleep 30
            done

    - name: validate-output
      container:
        image: registry.example.com/batch-tools:latest
        command: ["/bin/sh", "-c"]
        args:
          - |
            SOURCE=$(psql "$DB1_URL" -t -c "SELECT COUNT(*) FROM customer")
            TARGET=$(psql "$DB2_URL" -t -c "SELECT COUNT(*) FROM behavior_assessment.customer_rating WHERE batch_run_date = CURRENT_DATE")
            echo "Quelle: $SOURCE → Ziel: $TARGET"
            if [ "$SOURCE" -eq "$TARGET" ]; then
              echo "VALIDIERUNG ERFOLGREICH"
            else
              echo "WARNUNG: Differenz: $((SOURCE - TARGET))"
              exit 1
            fi
        envFrom:
          - secretRef:
              name: db-credentials
```

### B.8: Grafana Dashboard (Provisioning JSON)

```json
{
  "dashboard": {
    "title": "Batch Processing — 50M Records",
    "uid": "batch-processing-50m",
    "timezone": "Europe/Berlin",
    "refresh": "10s",
    "panels": [
      {
        "title": "Verarbeitete Datensätze / Sekunde",
        "type": "timeseries",
        "gridPos": { "x": 0, "y": 0, "w": 12, "h": 8 },
        "targets": [{
          "expr": "sum(rate(batch_records_processed_total[1m]))",
          "legendFormat": "Datensätze/s"
        }]
      },
      {
        "title": "Aktive Pods (KEDA)",
        "type": "stat",
        "gridPos": { "x": 12, "y": 0, "w": 6, "h": 4 },
        "targets": [{
          "expr": "kube_deployment_status_replicas{deployment='batch-processor', namespace='batch'}",
          "legendFormat": "Pods"
        }]
      },
      {
        "title": "Kafka Consumer Lag",
        "type": "timeseries",
        "gridPos": { "x": 12, "y": 4, "w": 6, "h": 4 },
        "targets": [{
          "expr": "sum(kafka_consumergroup_lag{consumergroup='batch-processor', topic='batch-job-orders'})",
          "legendFormat": "Lag (Nachrichten)"
        }]
      },
      {
        "title": "Job-Dauer (P95)",
        "type": "gauge",
        "gridPos": { "x": 18, "y": 0, "w": 6, "h": 4 },
        "targets": [{
          "expr": "histogram_quantile(0.95, sum(rate(batch_job_duration_seconds_bucket[5m])) by (le))",
          "legendFormat": "P95"
        }]
      },
      {
        "title": "Fehlerrate",
        "type": "timeseries",
        "gridPos": { "x": 18, "y": 4, "w": 6, "h": 4 },
        "targets": [{
          "expr": "sum(rate(batch_records_failed_total[5m]))",
          "legendFormat": "Fehler/s"
        }]
      },
      {
        "title": "CPU / Memory je Pod",
        "type": "timeseries",
        "gridPos": { "x": 0, "y": 8, "w": 12, "h": 8 },
        "targets": [
          {
            "expr": "avg(rate(container_cpu_usage_seconds_total{pod=~'batch-processor.*'}[1m]))",
            "legendFormat": "CPU (Kerne)"
          },
          {
            "expr": "avg(container_memory_working_set_bytes{pod=~'batch-processor.*'}) / 1024 / 1024",
            "legendFormat": "RAM (MB)"
          }
        ]
      },
      {
        "title": "Fortschritt (Gesamt)",
        "type": "stat",
        "gridPos": { "x": 12, "y": 8, "w": 12, "h": 8 },
        "targets": [{
          "expr": "sum(batch_records_processed_total) / (SELECT COUNT(*) FROM customer) * 100",
          "legendFormat": "Fortschritt %"
        }],
        "fieldConfig": {
          "defaults": {
            "unit": "percent",
            "max": 100,
            "thresholds": {
              "steps": [
                { "value": 0, "color": "red" },
                { "value": 50, "color": "yellow" },
                { "value": 90, "color": "green" }
              ]
            }
          }
        }
      }
    ]
  }
}
```

### B.9: Produktionshinweise (Variante B)

1. **Kafka-Partitionen:** Topic mit ≥50 Partitionen erstellen (= maxReplicaCount), damit jeder Pod eine eigene Partition bekommt.
2. **Dead Letter Queue:** Fehlgeschlagene Nachrichten in `batch-job-orders-dlq` Topic umleiten.
3. **Idempotenz:** `ON CONFLICT` im Writer sichert Wiederholbarkeit bei Pod-Neustarts.
4. **Connection Pool:** HikariCP `maximum-pool-size` auf Chunk-Size abstimmen, nicht höher als DB-Limits.
5. **Chunk vs. Page Size:** `chunk(250)` mit `pageSize(250)` — gleiche Werte vermeiden unnötige DB-Roundtrips.
6. **JVM-Tuning:** `-XX:MaxRAMPercentage=75` im Container, G1GC für gleichmäßige Pausen.
7. **Graceful Shutdown:** `spring.lifecycle.timeout-per-shutdown-phase=30s` damit laufende Chunks abgeschlossen werden.
8. **Monitoring-Schwellenwerte:** Alarm bei Lag > 10.000, Fehlerrate > 1%, Pod-CPU > 80%.

---

## Lessons Learned (01.03.2026)

### Boot 4.x / Spring Batch 6.x Stolperfallen

| Problem | Lösung |
|---|---|
| `spring-boot-starter-batch` speichert Metadaten nur in-memory | `spring-boot-starter-batch-jdbc` **manuell** hinzufügen |
| `spring.batch.jdbc.initialize-schema` wird ignoriert | Nur mit `starter-batch-jdbc` verfügbar; auf `always` setzen |
| `spring.batch.jdbc.isolation-level-for-create: ISOLATION_READ_COMMITTED` | Korrekt: `READ_COMMITTED` (ohne `ISOLATION_`-Prefix) |
| `@EnableBatchProcessing` | **Nicht verwenden** — Boot 4 verwaltet Batch automatisch |
| `JobBuilderFactory` / `StepBuilderFactory` | **Entfernt** — direkt `new JobBuilder()` / `new StepBuilder()` nutzen |

### DataSource-Konfiguration

| Problem | Lösung |
|---|---|
| HikariCP: `dataSource or jdbcUrl is required` | Bei Custom-Prefixen `jdbc-url` statt `url` verwenden |
| Batch-Metadaten in Geschäftsschema gemischt | Eigener `@BatchDataSource` mit `currentSchema=batch_metadata` |
| `table-prefix: batch_metadata.BATCH_` | **Nicht nötig** wenn `@BatchDataSource` auf eigene Schema-DS zeigt |
| `spring-boot-starter-data-jdbc` | **Nicht verwenden** — das ist Spring Data JDBC (Repositories), nicht nötig |

### Schema-Architektur (1 DB, 3 Schemas)

```
customers_source (PostgreSQL 17)
├── public              → Quelldaten (customer, 30M Records)
├── behavior_assessment → Zieltabellen (customer_rating, batch_error_log)
└── batch_metadata      → Spring Batch Metadaten (automatisch erstellt)
```

---

---

## Erkenntnisse & Lessons Learned

| Thema | Erkenntnis |
|---|---|
| **starter-batch vs starter-batch-jdbc** | Boot 4.x: `spring-boot-starter-batch` allein → in-memory Metadaten. Für DB-basiertes JobRepository ist `spring-boot-starter-batch-jdbc` **zwingend**. |
| **HikariCP jdbc-url** | Bei Custom-DataSource-Prefixen muss `jdbc-url` statt `url` verwendet werden. Boot-Autokonfiguration übersetzt `url` → `jdbcUrl` nur für `spring.datasource.*`. |
| **isolation-level-for-create** | Enum-Wert ist `READ_COMMITTED`, nicht `ISOLATION_READ_COMMITTED`. |
| **@BatchDataSource** | Separate Schema für Batch-Metadaten über eigenen DataSource mit `@BatchDataSource` + `currentSchema=batch_metadata`. Sauber getrennt ohne `table-prefix`. |
| **initialize-schema: always** | Funktioniert nur mit `spring-boot-starter-batch-jdbc`. Erstellt Tabellen in der Schema des `@BatchDataSource` DataSource. |
| **starter-data-jdbc vs starter-jdbc** | `spring-boot-starter-data-jdbc` bringt Spring Data JDBC (Repositories, Aggregat-Mapping) — hier unnötig. `spring-boot-starter-jdbc` reicht für JdbcTemplate. |
| **@EnableBatchProcessing** | In Boot 4 **nicht verwenden** — Boot verwaltet die Batch-Infrastruktur automatisch. Nutzung deaktiviert Boot-Autokonfiguration. |
| **Job-Wiederholung** | Spring Batch lehnt Job-Neustart ab wenn `JobInstance` mit gleichen Parametern bereits COMPLETED ist. Für tägliche Runs: `batch_run_date` als JobParameter. |

---

## Migrationspfad: A → B

Falls Variante A zu langsam wird, ist der Übergang zu Variante B minimal:

1. Reader/Processor/Writer bleiben **identisch**
2. `@StepScope` Parameter-Quelle ändern: `stepExecutionContext` → `jobParameters`
3. Kafka-Abhängigkeit + `JobOrderListener` hinzufügen
4. KEDA ScaledObject + Deployment YAML deployen
5. Argo Workflow für Orchestrierung aufsetzen

Die gesamte Geschäftslogik bleibt unverändert — nur die Orchestrierungsschicht wird ausgetauscht.
