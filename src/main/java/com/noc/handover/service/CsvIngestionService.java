package com.noc.handover.service;

import com.noc.handover.model.CellRecord;
import com.noc.handover.model.KpiStagingRow;
import com.noc.handover.model.MaintenanceRecord;
import com.noc.handover.model.PipelineState;
import com.noc.handover.model.PipelineStatus;
import com.noc.handover.model.RawKpiRecord;
import com.noc.handover.repository.IngestionRepository;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Streaming CSV ingestion pipeline for NOC-3725.
 * Uses 1 reader thread streaming via BufferedReader + Apache Commons CSV into a bounded
 * ArrayBlockingQueue(10,000), consumed by N worker threads writing batches of 2,000 to H2.
 */
@Service
public class CsvIngestionService {

    private static final Logger log = LoggerFactory.getLogger(CsvIngestionService.class);

    public static final int QUEUE_CAPACITY = 10_000;
    public static final int BATCH_SIZE = 2_000;

    private static final DateTimeFormatter MAINTENANCE_TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final IngestionRepository ingestionRepository;
    private final Path dataDir;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile PipelineStatus currentStatus = new PipelineStatus(
            PipelineState.IDLE, 0, 0L, 0L, 0L, 0.0, null, null, null
    );

    public CsvIngestionService(
            IngestionRepository ingestionRepository,
            @Value("${noc.data.dir:data}") String dataDir
    ) {
        this.ingestionRepository = ingestionRepository;
        this.dataDir = Paths.get(dataDir);
    }

    public CSVFormat defaultCsvFormat() {
        return CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .build();
    }

    public PipelineStatus getStatus() {
        return currentStatus;
    }

    public PipelineStatus runPipeline(int workers) {
        if (workers < 1) {
            throw new IllegalArgumentException("workers must be >= 1");
        }
        if (!running.compareAndSet(false, true)) {
            throw new PipelineConflictException("Pipeline run is already in progress.");
        }

        Instant startedAt = Instant.now();
        currentStatus = new PipelineStatus(
                PipelineState.RUNNING, workers, 0L, 0L, 0L, 0.0, startedAt, null, null
        );

        try {
            Path cellsPath = dataDir.resolve("cells.csv");
            Path maintenancePath = dataDir.resolve("maintenance.csv");
            Path kpiPath = dataDir.resolve("kpi_5min.csv");

            verifyReadableFile(cellsPath);
            verifyReadableFile(maintenancePath);
            verifyReadableFile(kpiPath);

            ingestionRepository.prepareCleanSlate();

            long startNanos = System.nanoTime();

            List<CellRecord> cells = readCells(cellsPath);
            int cellsCount = ingestionRepository.insertCells(cells);

            List<MaintenanceRecord> windows = readMaintenanceWindows(maintenancePath);
            int maintenanceCount = ingestionRepository.insertMaintenanceWindows(windows);

            long rawRows = streamAndStageKpi(kpiPath, workers);

            // Build secondary index after bulk load to avoid worker index lock contention
            ingestionRepository.createKpiStagingIndex();

            // Inspect observed vendor PRB distributions and register normalization scales
            ingestionRepository.inspectAndRegisterVendorPrbScales();

            // Deduplicate (R1), compute traffic deltas (R3), and normalize PRB (R7)
            long cleanReadings = ingestionRepository.populateCleanReadings();

            long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);
            long durationMs = Math.max(1L, elapsedNanos / 1_000_000L);
            double elapsedSeconds = elapsedNanos / 1_000_000_000.0;
            double rowsPerSecond = rawRows / elapsedSeconds;

            Instant completedAt = Instant.now();
            currentStatus = new PipelineStatus(
                    PipelineState.COMPLETED,
                    workers,
                    rawRows,
                    cleanReadings,
                    durationMs,
                    rowsPerSecond,
                    startedAt,
                    completedAt,
                    null
            );

            log.info(
                    "Pipeline COMPLETED: workers={}, cells={}, maintenance={}, rawRows={}, cleanReadings={}, durationMs={}, rowsPerSec={}",
                    workers, cellsCount, maintenanceCount, rawRows, cleanReadings, durationMs,
                    String.format("%.2f", rowsPerSecond)
            );
            return currentStatus;
        } catch (Exception ex) {
            Instant completedAt = Instant.now();
            currentStatus = new PipelineStatus(
                    PipelineState.FAILED,
                    workers,
                    currentStatus.rawRows(),
                    0L,
                    0L,
                    0.0,
                    startedAt,
                    completedAt,
                    ex.getMessage()
            );
            throw new IllegalStateException("Pipeline execution failed: " + ex.getMessage(), ex);
        } finally {
            running.set(false);
        }
    }

    public LateIngestionExecution ingestLateKpi() {
        return ingestLateKpi(dataDir.resolve("kpi_late.csv"));
    }

    public LateIngestionExecution ingestLateKpi(Path latePath) {
        if (!running.compareAndSet(false, true)) {
            throw new PipelineConflictException("Pipeline run is already in progress.");
        }

        try {
            verifyReadableFile(latePath);
            long startNanos = System.nanoTime();

            ingestionRepository.prepareLateStaging();

            long rawRowsRead = 0L;
            List<KpiStagingRow> batch = new ArrayList<>(BATCH_SIZE);
            try (BufferedReader reader = Files.newBufferedReader(latePath, StandardCharsets.UTF_8);
                 CSVParser parser = defaultCsvFormat().parse(reader)) {
                for (CSVRecord record : parser) {
                    rawRowsRead++;
                    batch.add(parseKpiRow(extractRawRecord(record)));
                    if (batch.size() >= BATCH_SIZE) {
                        ingestionRepository.insertLateStagingBatch(batch);
                        batch.clear();
                    }
                }
            }
            if (!batch.isEmpty()) {
                ingestionRepository.insertLateStagingBatch(batch);
                batch.clear();
            }

            IngestionRepository.LateApplySummary summary = ingestionRepository.applyLateStagingToClean();

            long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);
            long durationMs = Math.max(1L, elapsedNanos / 1_000_000L);

            PipelineStatus prev = currentStatus;
            currentStatus = new PipelineStatus(
                    PipelineState.COMPLETED,
                    prev.workers() > 0 ? prev.workers() : 1,
                    prev.rawRows() + rawRowsRead,
                    summary.cleanReadings(),
                    prev.durationMs() + durationMs,
                    prev.rowsPerSecond(),
                    prev.startedAt() != null ? prev.startedAt() : Instant.now(),
                    Instant.now(),
                    null
            );

            log.info(
                    "Late KPI ingestion COMPLETED: file={}, rawRows={}, inserted={}, replaced={}, ignored={}, affectedCells={}, cleanReadings={}, durationMs={}",
                    latePath.getFileName(), rawRowsRead, summary.insertedCount(), summary.replacedCount(),
                    summary.ignoredCount(), summary.affectedCells().size(), summary.cleanReadings(), durationMs
            );

            return new LateIngestionExecution(
                    latePath.getFileName().toString(),
                    rawRowsRead,
                    summary.insertedCount(),
                    summary.replacedCount(),
                    summary.ignoredCount(),
                    summary.affectedCells(),
                    durationMs,
                    summary.cleanReadings()
            );
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read late KPI file: " + ex.getMessage(), ex);
        } finally {
            running.set(false);
        }
    }

    public record LateIngestionExecution(
            String file,
            long rawRowsRead,
            long insertedCount,
            long replacedCount,
            long ignoredCount,
            List<String> affectedCells,
            long durationMs,
            long cleanReadings
    ) {
    }

    private long streamAndStageKpi(Path kpiPath, int workers)
            throws InterruptedException, ExecutionException {
        BlockingQueue<RawKpiRecord> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        AtomicBoolean aborted = new AtomicBoolean(false);
        AtomicLong rawRowsRead = new AtomicLong(0);

        ExecutorService readerExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "kpi-csv-reader");
            t.setDaemon(true);
            return t;
        });
        ExecutorService workerPool = Executors.newFixedThreadPool(workers, r -> {
            Thread t = new Thread(r, "kpi-staging-worker");
            t.setDaemon(true);
            return t;
        });

        try {
            List<Future<Long>> workerFutures = new ArrayList<>(workers);
            for (int i = 0; i < workers; i++) {
                workerFutures.add(workerPool.submit(() -> runWorker(queue, aborted)));
            }

            Future<Long> readerFuture = readerExecutor.submit(() ->
                    runReader(kpiPath, queue, workers, aborted, rawRowsRead)
            );

            long readCount = readerFuture.get();
            for (Future<Long> workerFuture : workerFutures) {
                workerFuture.get();
            }
            return readCount;
        } catch (InterruptedException ex) {
            aborted.set(true);
            Thread.currentThread().interrupt();
            throw ex;
        } catch (ExecutionException ex) {
            aborted.set(true);
            throw ex;
        } finally {
            readerExecutor.shutdownNow();
            workerPool.shutdownNow();
        }
    }

    private long runReader(
            Path kpiPath,
            BlockingQueue<RawKpiRecord> queue,
            int workers,
            AtomicBoolean aborted,
            AtomicLong rawRowsRead
    ) throws IOException, InterruptedException {
        CSVFormat format = defaultCsvFormat();
        try (BufferedReader reader = Files.newBufferedReader(kpiPath, StandardCharsets.UTF_8);
             CSVParser parser = format.parse(reader)) {
            for (CSVRecord record : parser) {
                if (aborted.get()) {
                    break;
                }
                RawKpiRecord raw = extractRawRecord(record);
                while (!aborted.get()) {
                    if (queue.offer(raw, 100, TimeUnit.MILLISECONDS)) {
                        rawRowsRead.incrementAndGet();
                        break;
                    }
                }
            }
        } catch (Exception ex) {
            aborted.set(true);
            throw ex;
        } finally {
            if (aborted.get()) {
                queue.clear();
            }
            for (int i = 0; i < workers; i++) {
                while (!queue.offer(RawKpiRecord.POISON_PILL, 100, TimeUnit.MILLISECONDS)) {
                    if (aborted.get()) {
                        queue.clear();
                    }
                }
            }
        }
        return rawRowsRead.get();
    }

    private long runWorker(BlockingQueue<RawKpiRecord> queue, AtomicBoolean aborted) {
        List<KpiStagingRow> batch = new ArrayList<>(BATCH_SIZE);
        long inserted = 0L;
        try {
            while (true) {
                RawKpiRecord raw = queue.take();
                if (raw == RawKpiRecord.POISON_PILL) {
                    break;
                }
                batch.add(parseKpiRow(raw));
                if (batch.size() >= BATCH_SIZE) {
                    ingestionRepository.insertKpiStagingBatch(batch);
                    inserted += batch.size();
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                ingestionRepository.insertKpiStagingBatch(batch);
                inserted += batch.size();
                batch.clear();
            }
            return inserted;
        } catch (InterruptedException ex) {
            aborted.set(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Worker interrupted while ingesting KPI rows", ex);
        } catch (Exception ex) {
            aborted.set(true);
            throw ex;
        }
    }

    private List<CellRecord> readCells(Path cellsPath) throws IOException {
        List<CellRecord> cells = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(cellsPath, StandardCharsets.UTF_8);
             CSVParser parser = defaultCsvFormat().parse(reader)) {
            for (CSVRecord record : parser) {
                String decommStr = trimToNull(record.get("decommissioned_at"));
                OffsetDateTime decommissionedAt = decommStr == null ? null : OffsetDateTime.parse(decommStr);
                cells.add(new CellRecord(
                        record.get("cell_id").trim(),
                        record.get("site_id").trim(),
                        record.get("cluster").trim(),
                        record.get("vendor").trim(),
                        Integer.parseInt(record.get("band_mhz").trim()),
                        record.get("status").trim(),
                        decommissionedAt
                ));
            }
        }
        return cells;
    }

    private List<MaintenanceRecord> readMaintenanceWindows(Path maintenancePath) throws IOException {
        List<MaintenanceRecord> windows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(maintenancePath, StandardCharsets.UTF_8);
             CSVParser parser = defaultCsvFormat().parse(reader)) {
            for (CSVRecord record : parser) {
                windows.add(new MaintenanceRecord(
                        record.get("ticket").trim(),
                        record.get("site_id").trim(),
                        record.get("activity").trim(),
                        LocalDateTime.parse(record.get("start_ist").trim(), MAINTENANCE_TS_FORMAT),
                        LocalDateTime.parse(record.get("end_ist").trim(), MAINTENANCE_TS_FORMAT)
                ));
            }
        }
        return windows;
    }

    private static RawKpiRecord extractRawRecord(CSVRecord record) {
        return new RawKpiRecord(
                record.get("ingest_seq"),
                record.get("ts"),
                record.get("cell_id"),
                record.get("dl_bytes_total"),
                record.get("prb_util"),
                record.get("rrc_conn"),
                record.get("drop_calls"),
                record.get("call_attempts"),
                record.get("avail_sec")
        );
    }

    private KpiStagingRow parseKpiRow(RawKpiRecord raw) {
        long ingestSeq = Long.parseLong(raw.getIngestSeq().trim());
        OffsetDateTime ts = OffsetDateTime.parse(raw.getTs().trim());
        String cellId = raw.getCellId().trim();
        Long dlBytesTotal = parseNullableLong(raw.getDlBytesTotal());
        Double prbUtil = parseNullableDouble(raw.getPrbUtil());
        Integer rrcConn = parseNullableInt(raw.getRrcConn());
        Integer dropCalls = parseNullableInt(raw.getDropCalls());
        Integer callAttempts = parseNullableInt(raw.getCallAttempts());
        Integer availSec = parseNullableInt(raw.getAvailSec());
        return new KpiStagingRow(
                ingestSeq, ts, cellId, dlBytesTotal, prbUtil,
                rrcConn, dropCalls, callAttempts, availSec
        );
    }

    private static Long parseNullableLong(String raw) {
        String trimmed = trimToNull(raw);
        return trimmed == null ? null : Long.parseLong(trimmed);
    }

    private static Double parseNullableDouble(String raw) {
        String trimmed = trimToNull(raw);
        return trimmed == null ? null : Double.parseDouble(trimmed);
    }

    private static Integer parseNullableInt(String raw) {
        String trimmed = trimToNull(raw);
        return trimmed == null ? null : Integer.parseInt(trimmed);
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void verifyReadableFile(Path path) {
        if (!Files.isReadable(path)) {
            throw new IllegalStateException("Required CSV file not readable: " + path.toAbsolutePath());
        }
    }
}
