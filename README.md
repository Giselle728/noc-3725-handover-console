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
- **Incident Detection & Maintenance Classification**:
  - **R4 & R5 Cell-Level Detection**: Marks a cell down only when `avail_sec = 0` (missing readings are not treated as downtime) and creates cell-level incidents for `>= 2` consecutive 5-minute down intervals, breaking streaks on up readings or missing intervals and using exclusive end timestamps.
  - **Same-Site Overlap Merging**: Merges overlapping cell-level incidents at the same `site_id` (`nextStart < currentEnd`; adjacent or cross-site intervals are never merged) while preserving affected cell IDs and underlying cell-level incident details.
  - **Planned vs Unplanned Classification**: Converts IST maintenance windows (`Asia/Kolkata`) to UTC and classifies a merged site-level incident as `PLANNED` (linking the matching ticket) only if the entire incident interval falls inside a maintenance window for that site; all other incidents are `UNPLANNED`.
- **Sleeping-Cell Detection**:
  - Compares Day 2 available intervals (`avail_sec > 0`, excluding `avail_sec = 0` downtime, missing readings, and `decommissioned`/inactive cells) against each cell's Day 1 time-of-day (`HH:mm`) baseline.
  - Excludes naturally low-traffic cells (`day1AvgBytesPerInterval < 25 MB` per 5-minute interval) and defines a normally busy interval as `day1SlotBytes >= max(10 MB, 0.50 * day1AvgBytesPerInterval)`.
  - Flags active cells with `>= 6` normally busy zero-traffic intervals on Day 2 and daily traffic change `<= -5.0%`, assigning `HIGH` vs `MEDIUM` confidence with Day 1/Day 2 GB and evidence summaries.
- **Global JSON Response Contract**: `GlobalApiResponseAdvice` (`ResponseBodyAdvice` + `@RestControllerAdvice`) and `ApiErrorController` guarantee every JSON response—including 4xx/5xx errors—contains top-level `"handover_ref": "NOC-3725"`.
- **Dashboard Shell**: Static dark NOC shell (`index.html`, `css/styles.css`, `js/app.js`, Chart.js) displaying live `/api/health` diagnostics.

> **Pending Features**: Interactive dashboard visualizations are **not yet implemented** and remain pending for the next milestone.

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

### `POST /api/incidents/detect`
Runs R4/R5 incident detection over `kpi_clean`, `cells`, and `maintenance_windows`, merges overlapping same-site incidents, classifies `PLANNED` vs `UNPLANNED` in `Asia/Kolkata`, and persists results to `site_incidents` and `cell_incidents` idempotently.

```bash
curl -s -X POST http://localhost:8080/api/incidents/detect
```

### `GET /api/incidents`
Retrieves persisted site-level incidents (including `affectedCellIds` and `cellIncidents`). Supports optional query filters: `cluster`, `site`, `vendor`, and `classification` (`PLANNED` or `UNPLANNED`).

```bash
curl -s "http://localhost:8080/api/incidents?classification=UNPLANNED"
```

### `GET /api/incidents/summary`
Retrieves total, planned, unplanned, and cell-level incident counts (with the same optional query filters).

```bash
curl -s http://localhost:8080/api/incidents/summary
```

### `POST /api/sleeping-cells/detect`
Runs Day 1 vs Day 2 baseline comparison over active cells in `kpi_clean` and `cells`, excluding missing readings, `avail_sec = 0` downtime, and naturally low-traffic cells, and persists suspects idempotently to `sleeping_cells`.

```bash
curl -s -X POST http://localhost:8080/api/sleeping-cells/detect
```

### `GET /api/sleeping-cells`
Retrieves persisted sleeping-cell suspects ordered by busy zero-traffic intervals descending. Supports optional query filters: `cluster`, `site`, and `vendor`.

```bash
curl -s "http://localhost:8080/api/sleeping-cells?vendor=ALPHA"
```

### `GET /api/sleeping-cells/summary`
Retrieves aggregated sleeping-cell counts (`totalSuspects`, `highConfidenceCount`, `mediumConfidenceCount`, `avgTrafficChangePercent`, `totalBusyZeroIntervals`, `vendorBreakdown`) with the same optional filters.

```bash
curl -s http://localhost:8080/api/sleeping-cells/summary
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
- **25 / 25 tests passing** (`SleepingCellIntegrationTests`: 9 tests, `IncidentIntegrationTests`: 11 tests, `NocHandoverApplicationTests`: 3 tests, `PipelineIntegrationTests`: 2 tests; 0 failures, 0 errors, 0 skipped).
- Verified dataset outputs:
  - **Clean readings**: `272,912`
  - **Total traffic**: `64,638.78 GB` (`64638.782369536`)
  - **Mean PRB utilization**: `42.09%` (`42.094682902752915`, excluding `1,418` `NULL` readings)
  - **Cell-level incidents**: `52`
  - **Merged site-level incidents**: `30` (`6` `PLANNED`, `24` `UNPLANNED`)
  - **Sleeping-cell suspects**: `5` (`MH3079-2`, `MH3007-1`, `MH5447-3`, `MH7958-2`, `MH9411-3`)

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
    │   │   │   ├── IncidentController.java
    │   │   │   ├── PipelineController.java
    │   │   │   └── SleepingCellController.java
    │   │   ├── model
    │   │   │   ├── AnalyticsSummary.java
    │   │   │   ├── ApiError.java
    │   │   │   ├── ApiResponse.java
    │   │   │   ├── CellAvailabilityReading.java
    │   │   │   ├── CellIncident.java
    │   │   │   ├── CellRecord.java
    │   │   │   ├── CellTrafficReading.java
    │   │   │   ├── DatasetSpec.java
    │   │   │   ├── HealthStatus.java
    │   │   │   ├── IncidentClassification.java
    │   │   │   ├── IncidentDetectionResult.java
    │   │   │   ├── IncidentSummary.java
    │   │   │   ├── KpiStagingRow.java
    │   │   │   ├── MaintenanceRecord.java
    │   │   │   ├── PipelineState.java
    │   │   │   ├── PipelineStatus.java
    │   │   │   ├── RawKpiRecord.java
    │   │   │   ├── SiteIncident.java
    │   │   │   ├── SleepingCellConfidence.java
    │   │   │   ├── SleepingCellDetectionResult.java
    │   │   │   ├── SleepingCellSummary.java
    │   │   │   ├── SleepingCellSuspect.java
    │   │   │   └── VendorPrbStats.java
    │   │   ├── repository
    │   │   │   ├── AnalyticsRepository.java
    │   │   │   ├── HealthRepository.java
    │   │   │   ├── IncidentRepository.java
    │   │   │   ├── IngestionRepository.java
    │   │   │   └── SleepingCellRepository.java
    │   │   └── service
    │   │       ├── AnalyticsService.java
    │   │       ├── CsvIngestionService.java
    │   │       ├── HealthService.java
    │   │       ├── IncidentService.java
    │   │       ├── PipelineConflictException.java
    │   │       └── SleepingCellService.java
    │   └── resources
    │       ├── application.properties
    │       ├── schema.sql
    │       └── static
    │           ├── index.html
    │           ├── css/styles.css
    │           └── js/app.js
    └── test
        └── java/com/noc/handover
            ├── IncidentIntegrationTests.java
            ├── NocHandoverApplicationTests.java
            ├── PipelineIntegrationTests.java
            └── SleepingCellIntegrationTests.java
```
