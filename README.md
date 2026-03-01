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

## 3. Kubernetes / Argo Workflows Deployment

### Prerequisites

| Tool | Version tested |
|---|---|
| Docker Desktop | 4.x |
| k3d | v5.8.3 |
| kubectl | 1.31+ |
| Helm | 3.x |
| Java | 21 |

### 3a. Start PostgreSQL with increased connection limit

```bash
docker run -d \
  --name postgres-test \
  -e POSTGRES_PASSWORD=postgres \
  -e POSTGRES_DB=customers_source \
  -p 5432:5432 \
  -v pgdata:/var/lib/postgresql/data \
  postgres:17

# Increase max_connections (required — Argo retries can exhaust the default 100)
docker exec postgres-test psql -U postgres \
  -c "ALTER SYSTEM SET max_connections = 300;" \
  -c "ALTER SYSTEM SET idle_in_transaction_session_timeout = '60s';"
docker restart postgres-test
```

Then create schemas (connect with any Postgres client):

```sql
CREATE SCHEMA IF NOT EXISTS customers_source;
CREATE SCHEMA IF NOT EXISTS behavior_assessment;
CREATE SCHEMA IF NOT EXISTS batch_metadata;
```

### 3b. Create k3d cluster

```bash
k3d cluster create rating-batch-cluster --agents 1 \
  --k3s-arg "--disable=traefik@server:0" --wait
```

> **Note:** `host.k3d.internal` DNS injection is broken in k3d v5.8.3.
> The manifests use `host.docker.internal` instead — works on Docker Desktop (Mac/Win).

### 3c. Build and import OCI image

```bash
# Build (skip integration tests — Testcontainers 2.0.3 / spring-boot-starter-batch-test conflict)
./mvnw spring-boot:build-image -DexcludedGroups=integration

# Import into k3d cluster (must repeat after every code change)
k3d image import rating-batch:0.0.1-SNAPSHOT --cluster rating-batch-cluster
```

### 3d. Install Helm charts

```bash
# Add repos (once)
helm repo add prometheus-community https://prometheus-community.github.io/helm-charts
helm repo add argo https://argoproj.github.io/argo-helm
helm repo update

# kube-prometheus-stack (Prometheus + Grafana + Alertmanager)
helm install kube-prometheus-stack prometheus-community/kube-prometheus-stack \
  --namespace monitoring --create-namespace \
  --values k8s/helm-values/kube-prometheus-stack-values.yaml

# Prometheus Pushgateway
helm install prometheus-pushgateway prometheus-community/prometheus-pushgateway \
  --namespace monitoring \
  --values k8s/helm-values/pushgateway-values.yaml

# Argo Workflows
helm install argo-workflows argo/argo-workflows \
  --namespace argo --create-namespace \
  --set server.authMode=server \
  --set workflow.serviceAccount.create=true
```

### 3e. Apply k8s manifests

```bash
kubectl create namespace batch --dry-run=client -o yaml | kubectl apply -f -

kubectl apply -f k8s/batch-db-secret.yaml
kubectl apply -f k8s/batch-config.yaml
kubectl apply -f k8s/batch-rbac.yaml
kubectl apply -f k8s/batch-cronworkflow.yaml
kubectl apply -f k8s/grafana-dashboard-batch.yaml
```

### 3f. Trigger a job run manually

The CronWorkflow uses an embedded spec (not a separate `WorkflowTemplate`), so `workflowTemplateRef` does not work.
Submit a Workflow with the full spec inline, or trigger from the Argo UI (see 3g).

```bash
kubectl create -n batch -f - <<'EOF'
apiVersion: argoproj.io/v1alpha1
kind: Workflow
metadata:
  generateName: customer-rating-batch-manual-
  namespace: batch
spec:
  serviceAccountName: batch-workflow-sa
  entrypoint: run-batch-job
  templates:
    - name: run-batch-job
      container:
        image: olexiy/rating-batch:latest
        imagePullPolicy: Always
        command: ["/cnb/process/web"]
        activeDeadlineSeconds: 1800
        envFrom:
          - secretRef:
              name: batch-db-secret
          - configMapRef:
              name: batch-config
        env:
          - name: POD_NAME
            valueFrom:
              fieldRef:
                fieldPath: metadata.name
        ports:
          - containerPort: 8080
        livenessProbe:
          httpGet:
            path: /actuator/health/liveness
            port: 8080
          initialDelaySeconds: 30
          periodSeconds: 30
          failureThreshold: 3
          timeoutSeconds: 10
        resources:
          requests:
            memory: 512Mi
            cpu: 500m
          limits:
            memory: 1Gi
            cpu: 2000m
EOF
```

Or use the Argo UI (see 3g) — submit from the `batch` namespace, select the `customer-rating-batch` CronWorkflow.

### 3g. Access UIs (port-forward)

```bash
# Argo Workflows
kubectl port-forward -n argo svc/argo-workflows-server 2746:2746
# → http://localhost:2746  (no login — server auth mode)

# Grafana
kubectl port-forward -n monitoring svc/kube-prometheus-stack-grafana 3000:80
# → http://localhost:3000  login: admin / grafana-admin

# Prometheus
kubectl port-forward -n monitoring svc/kube-prometheus-stack-prometheus 9090:9090
# → http://localhost:9090

# Pushgateway
kubectl port-forward -n monitoring svc/prometheus-pushgateway 9091:9091
# → http://localhost:9091/metrics
```

### 3h. Known limitations

| Issue | Workaround |
|---|---|
| `host.k3d.internal` DNS doesn't resolve in k3d v5.8.3 | Manifests use `host.docker.internal` |
| `imagePullPolicy: Never` required for local k3d | Image must be imported into k3d with `k3d image import` after every rebuild; production uses DockerHub + `imagePullPolicy: Always` |
| Pushgateway `ShutdownOperation.PUSH` removed in Boot 4 | Use `shutdown-operation: POST` in `application-k8s.yml` |
| PostgreSQL default `max_connections=100` exhausted by Argo retries | Run `ALTER SYSTEM SET max_connections = 300` (step 3a) |
| JVM stays alive after batch job completes | Fixed: `System.exit(SpringApplication.exit(...))` in main class |
| `workflowTemplateRef` doesn't work with CronWorkflow | The CronWorkflow has an embedded `workflowSpec`, not a separate `WorkflowTemplate`; submit manual runs with the full spec or via Argo UI |
| Actuator not reachable (port 8080 closed) | `spring-boot-starter-actuator` alone has no HTTP server; `spring-boot-starter-webflux` adds Netty on port 8080 for liveness/readiness probes |

---

## 4. GitOps — GitHub Actions → DockerHub

The pipeline is defined in `.github/workflows/ci.yml`.

### Jobs

| Job | Trigger | What it does |
|---|---|---|
| `unit-tests` | every push / PR | `./mvnw test -DexcludedGroups=integration` |
| `integration-tests` | every push / PR | `./mvnw test` (Testcontainers auto-starts PostgreSQL) |
| `build-and-push` | push to `main` only (after both test jobs pass) | Builds OCI image, tags with `${{ github.sha }}` + `latest`, pushes to DockerHub |

### Required GitHub secrets

| Secret | Description |
|---|---|
| `DOCKERHUB_USERNAME` | Your DockerHub username (e.g. `olexiy`) |
| `DOCKERHUB_TOKEN` | DockerHub access token (Settings → Security → Access Tokens) |

Go to **GitHub → Settings → Secrets and variables → Actions → New repository secret** to add them.

### Image reference

The CronWorkflow uses `olexiy/rating-batch:latest` with `imagePullPolicy: Always`.
After every merge to `main` the workflow pushes a fresh image and the next Argo run pulls it automatically.

```
GitHub push → Actions: unit-tests + integration-tests
                     → build-and-push (on main only)
                          → docker push olexiy/rating-batch:$SHA
                          → docker push olexiy/rating-batch:latest
                               → Argo CronWorkflow picks up :latest on next run
```

### Local k3d override

For local development without DockerHub:

```bash
# Build locally
./mvnw spring-boot:build-image -DexcludedGroups=integration

# Import into k3d
k3d image import rating-batch:0.0.1-SNAPSHOT --cluster rating-batch-cluster

# Temporarily patch the CronWorkflow to use local image
kubectl patch cronworkflow customer-rating-batch -n batch --type='json' \
  -p='[
    {"op":"replace","path":"/spec/workflowSpec/templates/0/container/image","value":"rating-batch:0.0.1-SNAPSHOT"},
    {"op":"replace","path":"/spec/workflowSpec/templates/0/container/imagePullPolicy","value":"Never"}
  ]'
```

---

## 5. Configuration reference

All `batch.*` properties are in `src/main/resources/application.yml`.

| Property | Default | Description |
|---|---|---|
| `batch.core-threads` | `8` | Worker thread pool core size |
| `batch.grid-size` | `16` | Number of partitions |
| `batch.chunk-size` | `500` | Chunk size = page size (keep equal) |
| `batch.performance-log.path` | `performance-log.md` | Performance report file path (override via env `BATCH_PERFORMANCE__LOG_PATH`) |
| `spring.datasource.source.hikari.maximum-pool-size` | `10` | Source pool (≥ core-threads + 2) |
| `spring.datasource.target.hikari.maximum-pool-size` | `20` | Target pool (≥ grid-size + 4) |
| `spring.datasource.batch-metadata.hikari.maximum-pool-size` | `5` | Batch metadata pool |

---

## 6. Tests

### 5a. Unit tests (no Docker, no database required)

```bash
./mvnw test -DexcludedGroups=integration
```

| Test class | Coverage |
|---|---|
| `CustomerProcessorTest` | `calculateReliability` boundary values, field mapping |
| `PartitionCalculationTest` | `buildPartitions()` — range math, overlap, coverage, overflow |
| `ErrorProtocolListenerTest` | Skip logging: phases READ/PROCESS/WRITE, null message guard |

### 5b. Integration tests (Docker required — Testcontainers starts PostgreSQL automatically)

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

### 5c. OCI Image build

```bash
./mvnw spring-boot:build-image
```

Builds a layered OCI image tagged `rating-batch:0.0.1-SNAPSHOT`. Requires Docker.
JVM flags (`-XX:MaxRAMPercentage=75 -XX:+UseG1GC`) should be set via `JAVA_TOOL_OPTIONS`
in the OpenShift manifest, not baked into the image.

### 5d. Health probe endpoints (after `spring-boot:run`)

```bash
curl localhost:8080/actuator/health/liveness
curl localhost:8080/actuator/health/readiness
```

OpenShift probe config (reference):
- Liveness: `GET /actuator/health/liveness`, `initialDelaySeconds: 30`
- Readiness: `GET /actuator/health/readiness`, `initialDelaySeconds: 10`

### 5e. Testing rule

**Tests are written alongside every code change.** When adding or modifying production code:
1. Write or update unit tests first (no Spring context, fast).
2. Add integration tests for job-level behaviour changes.
3. Never skip tests to "fix later" — a failing test is a blocker.

---

## 7. Performance baseline

| Dataset | Threads | Environment | Duration | Throughput |
|---|---|---|---|---|
| 10M records | 4 core / 16 max | Local JVM | ~70 s | ~145 000 rec/s |
| 20M records | 8 core / 16 max | k3d (Docker) | ~213 s | ~94 000 rec/s |

> **Note:** k3d runs inside Docker with shared CPU/memory — throughput is lower than a dedicated node.
> Corporate OpenShift nodes will vary; use Prometheus metrics (`batch_job_duration_seconds`, pool utilisation) to tune `core-threads` and `chunk-size` per environment.

Results are appended to `performance-log.md` after each run.

---

## 8. Critical notes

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
