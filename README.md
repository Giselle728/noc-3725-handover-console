# NOC-3725 Night Shift Handover Console

Spring Boot + H2 embedded database backend and dashboard shell for **NOC-3725**, a locally runnable Network Operations Centre (NOC) night-shift handover console.

## Current Implemented Features

- **Spring Boot Application & Embedded H2 Database**: Configured with Spring Web, Spring JDBC, HikariCP, and H2 (`jdbc:h2:mem:noc3725`), with no login/authentication or Docker required.
- **Streaming & Concurrent CSV Ingestion Pipeline**:
  - Streams `data/kpi_5min.csv` incrementally via `BufferedReader` and Apache Commons CSV (`CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build()`) without loading the full file into memory.
  - Bounded `ArrayBlockingQueue` (capacity `10,000`) between 1 reader thread and `N` configurable worker threads (`workers >= 1`), shutting down cleanly via `N` poison-pill sentinel objects.
  - Workers parse rows and bulk-insert into `kpi_staging` in batches of `2,000` using `JdbcTemplate.batchUpdate`, preserving `ingest_seq` as `BIGINT` and blank numeric fields (including `prb_util`) as SQL `NULL`.
  - Secondary index `idx_kpi_staging_dedup` on `(cell_id, ts, ingest_seq)` is dropped before bulk load and created after all workers finish to avoid index lock contention.
  - Idempotent re-runs (truncates staging/clean tables at the start of each run) and concurrency protection (`HTTP 409 Conflict` if a run is already in progress).
- **Post-Processing & Analytics**:
  - **R1 Deduplication**: Retains only the single record with the highest `ingest_seq` per `(cell_id, ts)`.
  - **R3 Traffic Calculation**: Orders clean readings by `(cell_id, ts ASC)`; first reading contributes `0` bytes, `current >= previous` adds `current - previous`, counter resets (`current < previous`) add `current`, converted to decimal GB (`/ 1,000,000,000.0`).
  - **R7 PRB Normalization**: Dynamically inspects per-vendor `prb_util` distributions from staged data, normalizes `0..1` vendors (`CHARLIE`) by `* 100.0`, and computes mean PRB across clean readings excluding `NULL`.
- **Global JSON Response Contract**: `GlobalApiResponseAdvice` (`ResponseBodyAdvice` + `@RestControllerAdvice`) and `ApiErrorController` guarantee every JSON response—including 4xx/5xx errors—contains top-level `"handover_ref": "NOC-3725"`.
- **Dashboard Shell**: Static dark NOC shell (`index.html`, `css/styles.css`, `js/app.js`, Chart.js) displaying live `/api/health` diagnostics.

> **Pending Features**: Incident detection, sleeping-cell detection, and interactive dashboard visualizations are **not yet implemented** and remain pending for upcoming milestones.

---

## Requirements

- **Java 21** (verified with Java `21.0.10` LTS)
- **Maven 3.8+** (verified with Apache Maven `3.8.4`)

---

## Setup & Run Locally

### 1. Run Tests

```bash
mvn test
```

### 2. Package & Start the Application

```bash
mvn package
java -jar target/noc-3725-0.1.0-SNAPSHOT.jar
```

Or run directly with Maven:

```bash
mvn spring-boot:run
```

The server starts on `http://localhost:8080`:
- **Dashboard Shell**: `http://localhost:8080/`
- **H2 Console**: `http://localhost:8080/h2-console` (JDBC URL: `jdbc:h2:mem:noc3725`, User: `sa`, empty password)

---

## API Endpoints

Every JSON response includes `"handover_ref": "NOC-3725"`.

### `GET /api/health`
Checks application and H2 JDBC (`SELECT 1`) health and reports expected CSV input files.

```bash
curl -s http://localhost:8080/api/health
```

### `POST /api/pipeline/run?workers=4`
Triggers an idempotent ingestion + post-processing run from `data/`.
- `workers` (optional, default `4`): must be `>= 1` (returns `HTTP 400` otherwise).
- Returns `HTTP 409` if a pipeline run is already active.

```bash
curl -s -X POST "http://localhost:8080/api/pipeline/run?workers=4"
```

### `GET /api/pipeline/status`
Returns the latest pipeline execution state and throughput metrics (`state`, `workers`, `rawRows`, `cleanReadings`, `durationMs`, `rowsPerSecond`).

```bash
curl -s http://localhost:8080/api/pipeline/status
```

### `GET /api/analytics/summary`
Returns clean KPI summary metrics (`cleanReadings`, `totalTrafficGb`, `meanPrbPercent`, `vendorPrbStats`).

```bash
curl -s http://localhost:8080/api/analytics/summary
```

---

## PRB Vendor Scale Discrepancy (`data/kpi_5min.csv` + `data/cells.csv`)

Inspecting raw `prb_util` distributions per vendor across `278,449` raw rows (`272,912` deduplicated readings; `1,418` clean rows have `NULL` `prb_util`) revealed a scale discrepancy:

| Vendor | Clean Non-Null | Clean Nulls | Raw Min | Raw P50 | Raw P95 | Raw Max | Detected Scale | Normalization Applied |
|---|---:|---:|---:|---:|---:|---:|---|---|
| `ALPHA` | `115,343` | `631` | `0.0` | `49.23` | `78.06` | `99.5` | `0..100` | `× 1.0` |
| `BRAVO` | `102,150` | `510` | `0.0` | `49.14` | `78.28` | `99.5` | `0..100` | `× 1.0` |
| `CHARLIE` | `54,001` | `277` | `0.0` | `0.4923` | `0.785` | `0.995` | `0..1` | `× 100.0` |

`ALPHA` and `BRAVO` report PRB utilization in `0..100` percentage units, whereas `CHARLIE` reports a `0..1` ratio and is normalized to `0..100%` during clean table population.

---

## Current Test & Benchmark Results

### Integration Tests (`mvn test`)
- **5 / 5 tests passing** (`NocHandoverApplicationTests`: 3 tests, `PipelineIntegrationTests`: 2 tests; 0 failures, 0 errors, 0 skipped).
- Verified dataset outputs:
  - **Clean readings**: `272,912`
  - **Total traffic**: `64,638.78 GB` (`64638.782369536`)
  - **Mean PRB utilization**: `42.09%` (`42.094682902752915`, excluding `1,418` `NULL` readings)

### Live Endpoint Benchmark (`java -jar target/noc-3725-0.1.0-SNAPSHOT.jar`)

| Workers | Raw Rows | Clean Readings | Elapsed Time (ms) | Throughput (rows/sec) |
|---:|---:|---:|---:|---:|
| `1` | `278,449` | `272,912` | `5,920` | `47,028.92` |
| `4` | `278,449` | `272,912` | `4,488` | `62,034.79` |

---

## Project Structure

```text
.
├── data
│   ├── cells.csv
│   ├── kpi_5min.csv
│   └── maintenance.csv
├── pom.xml
├── README.md
└── src
    ├── main
    │   ├── java/com/noc/handover
    │   │   ├── NocHandoverApplication.java
    │   │   ├── controller
    │   │   │   ├── AnalyticsController.java
    │   │   │   ├── ApiErrorController.java
    │   │   │   ├── GlobalApiResponseAdvice.java
    │   │   │   ├── HealthController.java
    │   │   │   └── PipelineController.java
    │   │   ├── model
    │   │   │   ├── AnalyticsSummary.java
    │   │   │   ├── ApiError.java
    │   │   │   ├── ApiResponse.java
    │   │   │   ├── CellRecord.java
    │   │   │   ├── DatasetSpec.java
    │   │   │   ├── HealthStatus.java
    │   │   │   ├── KpiStagingRow.java
    │   │   │   ├── MaintenanceRecord.java
    │   │   │   ├── PipelineState.java
    │   │   │   ├── PipelineStatus.java
    │   │   │   ├── RawKpiRecord.java
    │   │   │   └── VendorPrbStats.java
    │   │   ├── repository
    │   │   │   ├── AnalyticsRepository.java
    │   │   │   ├── HealthRepository.java
    │   │   │   └── IngestionRepository.java
    │   │   └── service
    │   │       ├── AnalyticsService.java
    │   │       ├── CsvIngestionService.java
    │   │       ├── HealthService.java
    │   │       └── PipelineConflictException.java
    │   └── resources
    │       ├── application.properties
    │       ├── schema.sql
    │       └── static
    │           ├── index.html
    │           ├── css/styles.css
    │           └── js/app.js
    └── test
        └── java/com/noc/handover
            ├── NocHandoverApplicationTests.java
            └── PipelineIntegrationTests.java
```
