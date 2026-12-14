package com.noc.handover.repository;

import com.noc.handover.model.CellRecord;
import com.noc.handover.model.KpiStagingRow;
import com.noc.handover.model.MaintenanceRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * JDBC repository managing H2 staging tables, batch ingestion, post-load indexing,
 * deduplication (R1), traffic delta calculation (R3), and PRB normalization (R7).
 */
@Repository
public class IngestionRepository {

    private static final Logger log = LoggerFactory.getLogger(IngestionRepository.class);

    private static final String INSERT_CELL_STAGING_SQL = """
            INSERT INTO cells_staging (cell_id, site_id, cluster, vendor, band_mhz, status, decommissioned_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_MAINTENANCE_STAGING_SQL = """
            INSERT INTO maintenance_staging (ticket, site_id, activity, start_ist, end_ist)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final String INSERT_KPI_STAGING_SQL = """
            INSERT INTO kpi_staging (
                ingest_seq, ts, cell_id, dl_bytes_total, prb_util,
                rrc_conn, drop_calls, call_attempts, avail_sec
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_LATE_STAGING_SQL = """
            INSERT INTO kpi_late_staging (
                ingest_seq, ts, cell_id, dl_bytes_total, prb_util,
                rrc_conn, drop_calls, call_attempts, avail_sec
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public IngestionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Clears staging and clean tables and drops kpi_staging secondary index prior to bulk insert.
     */
    public void prepareCleanSlate() {
        jdbcTemplate.execute("DROP INDEX IF EXISTS idx_kpi_staging_dedup");
        jdbcTemplate.execute("DELETE FROM cell_incidents");
        jdbcTemplate.execute("DELETE FROM site_incidents");
        jdbcTemplate.execute("DELETE FROM sleeping_cell_streaks");
        jdbcTemplate.execute("DELETE FROM sleeping_cells");
        jdbcTemplate.execute("TRUNCATE TABLE kpi_clean");
        jdbcTemplate.execute("TRUNCATE TABLE kpi_staging");
        jdbcTemplate.execute("TRUNCATE TABLE kpi_late_staging");
        jdbcTemplate.execute("TRUNCATE TABLE cells");
        jdbcTemplate.execute("TRUNCATE TABLE cells_staging");
        jdbcTemplate.execute("TRUNCATE TABLE maintenance_windows");
        jdbcTemplate.execute("TRUNCATE TABLE maintenance_staging");
        jdbcTemplate.execute("TRUNCATE TABLE vendor_prb_scale");
    }

    public int insertCells(List<CellRecord> cells) {
        if (cells.isEmpty()) {
            return 0;
        }
        jdbcTemplate.batchUpdate(INSERT_CELL_STAGING_SQL, cells, cells.size(), (PreparedStatement ps, CellRecord cell) -> {
            ps.setString(1, cell.cellId());
            ps.setString(2, cell.siteId());
            ps.setString(3, cell.cluster());
            ps.setString(4, cell.vendor());
            ps.setInt(5, cell.bandMhz());
            ps.setString(6, cell.status());
            if (cell.decommissionedAt() == null) {
                ps.setNull(7, Types.TIMESTAMP_WITH_TIMEZONE);
            } else {
                ps.setObject(7, cell.decommissionedAt());
            }
        });
        return jdbcTemplate.update("""
                INSERT INTO cells (cell_id, site_id, cluster, vendor, band_mhz, status, decommissioned_at)
                SELECT cell_id, site_id, cluster, vendor, band_mhz, status, decommissioned_at
                FROM cells_staging
                """);
    }

    public int insertMaintenanceWindows(List<MaintenanceRecord> windows) {
        if (windows.isEmpty()) {
            return 0;
        }
        jdbcTemplate.batchUpdate(INSERT_MAINTENANCE_STAGING_SQL, windows, windows.size(),
                (PreparedStatement ps, MaintenanceRecord mw) -> {
                    ps.setString(1, mw.ticket());
                    ps.setString(2, mw.siteId());
                    ps.setString(3, mw.activity());
                    ps.setTimestamp(4, Timestamp.valueOf(mw.startIst()));
                    ps.setTimestamp(5, Timestamp.valueOf(mw.endIst()));
                });
        return jdbcTemplate.update("""
                INSERT INTO maintenance_windows (ticket, site_id, activity, start_ist, end_ist)
                SELECT ticket, site_id, activity, start_ist, end_ist
                FROM maintenance_staging
                """);
    }

    public void insertKpiStagingBatch(List<KpiStagingRow> batch) {
        if (batch.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_KPI_STAGING_SQL, batch, batch.size(),
                IngestionRepository::bindStagingRow);
    }

    public void prepareLateStaging() {
        jdbcTemplate.execute("TRUNCATE TABLE kpi_late_staging");
    }

    public void insertLateStagingBatch(List<KpiStagingRow> batch) {
        if (batch.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_LATE_STAGING_SQL, batch, batch.size(),
                IngestionRepository::bindStagingRow);
    }

    private static void bindStagingRow(PreparedStatement ps, KpiStagingRow row) throws java.sql.SQLException {
        ps.setLong(1, row.ingestSeq());
        ps.setObject(2, row.ts());
        ps.setString(3, row.cellId());
        setNullableLong(ps, 4, row.dlBytesTotal());
        setNullableDouble(ps, 5, row.prbUtil());
        setNullableInt(ps, 6, row.rrcConn());
        setNullableInt(ps, 7, row.dropCalls());
        setNullableInt(ps, 8, row.callAttempts());
        setNullableInt(ps, 9, row.availSec());
    }

    /**
     * Builds index on (cell_id, ts, ingest_seq) after worker bulk inserts complete
     * to accelerate deduplication without write-time lock contention.
     */
    public void createKpiStagingIndex() {
        jdbcTemplate.execute("CREATE INDEX idx_kpi_staging_dedup ON kpi_staging (cell_id, ts, ingest_seq)");
    }

    /**
     * Inspects actual raw prb_util distributions per vendor from staged data,
     * logs the observed scale (0..1 vs 0..100), and persists normalization factors.
     */
    public void inspectAndRegisterVendorPrbScales() {
        String inspectionSql = """
                SELECT
                    c.vendor,
                    COUNT(s.prb_util) AS non_null_count,
                    COUNT(*) - COUNT(s.prb_util) AS null_count,
                    MIN(s.prb_util) AS raw_min,
                    MAX(s.prb_util) AS raw_max,
                    PERCENTILE_CONT(0.50) WITHIN GROUP (ORDER BY s.prb_util) AS raw_p50,
                    PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY s.prb_util) AS raw_p95
                FROM kpi_staging s
                JOIN cells c ON c.cell_id = s.cell_id
                GROUP BY c.vendor
                ORDER BY c.vendor
                """;

        List<VendorScaleDecision> decisions = jdbcTemplate.query(inspectionSql, (rs, rowNum) -> {
            String vendor = rs.getString("vendor");
            long nonNullCount = rs.getLong("non_null_count");
            long nullCount = rs.getLong("null_count");
            Double rawMin = getNullableDouble(rs, "raw_min");
            Double rawMax = getNullableDouble(rs, "raw_max");
            Double rawP50 = getNullableDouble(rs, "raw_p50");
            Double rawP95 = getNullableDouble(rs, "raw_p95");

            boolean isUnitScale = rawMax != null && rawMax <= 1.0;
            double factor = isUnitScale ? 100.0 : 1.0;
            String detectedScale = isUnitScale ? "0..1" : "0..100";

            log.info(
                    "PRB scale inspection - vendor={}, nonNull={}, nulls={}, min={}, p50={}, p95={}, max={}, detectedScale={}, multiplier={}",
                    vendor, nonNullCount, nullCount, rawMin, rawP50, rawP95, rawMax, detectedScale, factor
            );
            return new VendorScaleDecision(vendor, factor, detectedScale);
        });

        if (!decisions.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO vendor_prb_scale (vendor, scale_factor, detected_scale) VALUES (?, ?, ?)",
                    new ArrayList<>(decisions),
                    decisions.size(),
                    (ps, d) -> {
                        ps.setString(1, d.vendor());
                        ps.setDouble(2, d.factor());
                        ps.setString(3, d.detectedScale());
                    }
            );
        }
    }

    /**
     * Populates kpi_clean applying:
     * - R1 deduplication: keep highest ingest_seq per (cell_id, ts)
     * - R3 traffic delta: ordered by (cell_id, ts ASC), first reading=0,
     *   current >= previous -> current - previous, current < previous -> current (reset)
     * - R7 PRB normalization: multiply 0..1 vendors by 100, keep NULL as SQL NULL
     */
    public long populateCleanReadings() {
        int inserted = jdbcTemplate.update("""
                INSERT INTO kpi_clean (
                    cell_id, ts, ingest_seq, dl_bytes_total, dl_bytes_delta,
                    prb_util_raw, prb_util_pct, rrc_conn, drop_calls, call_attempts, avail_sec
                )
                WITH ranked AS (
                    SELECT
                        s.cell_id,
                        s.ts,
                        s.ingest_seq,
                        s.dl_bytes_total,
                        s.prb_util,
                        s.rrc_conn,
                        s.drop_calls,
                        s.call_attempts,
                        s.avail_sec,
                        ROW_NUMBER() OVER (PARTITION BY s.cell_id, s.ts ORDER BY s.ingest_seq DESC) AS rn
                    FROM kpi_staging s
                ),
                dedup AS (
                    SELECT
                        r.cell_id,
                        r.ts,
                        r.ingest_seq,
                        r.dl_bytes_total,
                        LAG(r.dl_bytes_total) OVER (PARTITION BY r.cell_id ORDER BY r.ts ASC) AS prev_dl_bytes,
                        r.prb_util,
                        COALESCE(vs.scale_factor, 1.0) AS scale_factor,
                        r.rrc_conn,
                        r.drop_calls,
                        r.call_attempts,
                        r.avail_sec
                    FROM ranked r
                    LEFT JOIN cells c ON c.cell_id = r.cell_id
                    LEFT JOIN vendor_prb_scale vs ON vs.vendor = c.vendor
                    WHERE r.rn = 1
                )
                SELECT
                    cell_id,
                    ts,
                    ingest_seq,
                    dl_bytes_total,
                    CASE
                        WHEN dl_bytes_total IS NULL THEN 0
                        WHEN prev_dl_bytes IS NULL THEN 0
                        WHEN dl_bytes_total >= prev_dl_bytes THEN dl_bytes_total - prev_dl_bytes
                        ELSE dl_bytes_total
                    END AS dl_bytes_delta,
                    prb_util AS prb_util_raw,
                    CASE
                        WHEN prb_util IS NULL THEN NULL
                        ELSE prb_util * scale_factor
                    END AS prb_util_pct,
                    rrc_conn,
                    drop_calls,
                    call_attempts,
                    avail_sec
                FROM dedup
                """);
        return inserted;
    }

    /**
     * Applies staged late KPI rows to kpi_clean using R1 (highest ingest_seq wins per (cell_id, ts)),
     * normalizes prb_util using registered vendor scales, and recalculates R3 traffic deltas
     * for affected cells without re-reading kpi_5min.csv.
     */
    @Transactional
    public LateApplySummary applyLateStagingToClean() {
        List<KpiStagingRow> stagedRows = jdbcTemplate.query("""
                SELECT ingest_seq, ts, cell_id, dl_bytes_total, prb_util,
                       rrc_conn, drop_calls, call_attempts, avail_sec
                FROM kpi_late_staging
                ORDER BY cell_id ASC, ts ASC, ingest_seq DESC
                """, (rs, rowNum) -> new KpiStagingRow(
                rs.getLong("ingest_seq"),
                rs.getObject("ts", OffsetDateTime.class),
                rs.getString("cell_id"),
                getNullableLong(rs, "dl_bytes_total"),
                getNullableDouble(rs, "prb_util"),
                getNullableInt(rs, "rrc_conn"),
                getNullableInt(rs, "drop_calls"),
                getNullableInt(rs, "call_attempts"),
                getNullableInt(rs, "avail_sec")
        ));

        long ignoredCount = 0L;
        Map<CellTsKey, KpiStagingRow> dedupLate = new LinkedHashMap<>();
        for (KpiStagingRow row : stagedRows) {
            CellTsKey key = new CellTsKey(row.cellId(), row.ts());
            if (!dedupLate.containsKey(key)) {
                dedupLate.put(key, row);
            } else {
                // Lower or equal ingest_seq within the late file itself is ignored
                ignoredCount++;
            }
        }

        Map<String, Double> cellScaleFactors = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT c.cell_id, COALESCE(vs.scale_factor, 1.0) AS scale_factor
                FROM cells c
                LEFT JOIN vendor_prb_scale vs ON vs.vendor = c.vendor
                """, rs -> {
            cellScaleFactors.put(rs.getString("cell_id"), rs.getDouble("scale_factor"));
        });

        List<LateUpsertItem> toInsert = new ArrayList<>();
        List<LateUpsertItem> toUpdate = new ArrayList<>();
        Set<String> affectedCells = new TreeSet<>();

        for (KpiStagingRow late : dedupLate.values()) {
            List<Long> existingSeqs = jdbcTemplate.query(
                    "SELECT ingest_seq FROM kpi_clean WHERE cell_id = ? AND ts = ?",
                    (rs, rowNum) -> rs.getLong("ingest_seq"),
                    late.cellId(),
                    late.ts()
            );

            double scaleFactor = cellScaleFactors.getOrDefault(late.cellId(), 1.0);
            Double prbPct = late.prbUtil() == null ? null : late.prbUtil() * scaleFactor;

            if (existingSeqs.isEmpty()) {
                toInsert.add(new LateUpsertItem(late, prbPct));
                affectedCells.add(late.cellId());
            } else {
                long existingSeq = existingSeqs.get(0);
                if (late.ingestSeq() > existingSeq) {
                    toUpdate.add(new LateUpsertItem(late, prbPct));
                    affectedCells.add(late.cellId());
                } else {
                    ignoredCount++;
                }
            }
        }

        if (!toInsert.isEmpty()) {
            jdbcTemplate.batchUpdate("""
                    INSERT INTO kpi_clean (
                        cell_id, ts, ingest_seq, dl_bytes_total, dl_bytes_delta,
                        prb_util_raw, prb_util_pct, rrc_conn, drop_calls, call_attempts, avail_sec
                    ) VALUES (?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?)
                    """, toInsert, toInsert.size(), (ps, item) -> {
                KpiStagingRow r = item.row();
                ps.setString(1, r.cellId());
                ps.setObject(2, r.ts());
                ps.setLong(3, r.ingestSeq());
                setNullableLong(ps, 4, r.dlBytesTotal());
                setNullableDouble(ps, 5, r.prbUtil());
                setNullableDouble(ps, 6, item.prbUtilPct());
                setNullableInt(ps, 7, r.rrcConn());
                setNullableInt(ps, 8, r.dropCalls());
                setNullableInt(ps, 9, r.callAttempts());
                setNullableInt(ps, 10, r.availSec());
            });
        }

        if (!toUpdate.isEmpty()) {
            jdbcTemplate.batchUpdate("""
                    UPDATE kpi_clean
                    SET ingest_seq = ?,
                        dl_bytes_total = ?,
                        prb_util_raw = ?,
                        prb_util_pct = ?,
                        rrc_conn = ?,
                        drop_calls = ?,
                        call_attempts = ?,
                        avail_sec = ?
                    WHERE cell_id = ? AND ts = ?
                    """, toUpdate, toUpdate.size(), (ps, item) -> {
                KpiStagingRow r = item.row();
                ps.setLong(1, r.ingestSeq());
                setNullableLong(ps, 2, r.dlBytesTotal());
                setNullableDouble(ps, 3, r.prbUtil());
                setNullableDouble(ps, 4, item.prbUtilPct());
                setNullableInt(ps, 5, r.rrcConn());
                setNullableInt(ps, 6, r.dropCalls());
                setNullableInt(ps, 7, r.callAttempts());
                setNullableInt(ps, 8, r.availSec());
                ps.setString(9, r.cellId());
                ps.setObject(10, r.ts());
            });
        }

        for (String cellId : affectedCells) {
            recalculateDeltasForCell(cellId);
        }

        Long cleanReadings = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM kpi_clean", Long.class);
        long cleanCount = cleanReadings != null ? cleanReadings : 0L;

        return new LateApplySummary(
                toInsert.size(),
                toUpdate.size(),
                ignoredCount,
                List.copyOf(affectedCells),
                cleanCount
        );
    }

    private void recalculateDeltasForCell(String cellId) {
        List<CellCounterRow> rows = jdbcTemplate.query("""
                SELECT ts, dl_bytes_total, dl_bytes_delta
                FROM kpi_clean
                WHERE cell_id = ?
                ORDER BY ts ASC
                """, (rs, rowNum) -> new CellCounterRow(
                rs.getObject("ts", OffsetDateTime.class),
                getNullableLong(rs, "dl_bytes_total"),
                rs.getLong("dl_bytes_delta")
        ), cellId);

        List<DeltaUpdate> updates = new ArrayList<>();
        Long prevBytes = null;
        for (int i = 0; i < rows.size(); i++) {
            CellCounterRow row = rows.get(i);
            long expectedDelta;
            if (i == 0 || row.dlBytesTotal() == null || prevBytes == null) {
                expectedDelta = 0L;
            } else if (row.dlBytesTotal() >= prevBytes) {
                expectedDelta = row.dlBytesTotal() - prevBytes;
            } else {
                // Counter restart/reset
                expectedDelta = row.dlBytesTotal();
            }
            prevBytes = row.dlBytesTotal();

            if (expectedDelta != row.currentDelta()) {
                updates.add(new DeltaUpdate(row.ts(), expectedDelta));
            }
        }

        if (!updates.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "UPDATE kpi_clean SET dl_bytes_delta = ? WHERE cell_id = ? AND ts = ?",
                    updates,
                    updates.size(),
                    (ps, upd) -> {
                        ps.setLong(1, upd.delta());
                        ps.setString(2, cellId);
                        ps.setObject(3, upd.ts());
                    }
            );
        }
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static void setNullableDouble(PreparedStatement ps, int index, Double value) throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.DOUBLE);
        } else {
            ps.setDouble(index, value);
        }
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value) throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static Long getNullableLong(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        long val = rs.getLong(col);
        return rs.wasNull() ? null : val;
    }

    private static Integer getNullableInt(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        int val = rs.getInt(col);
        return rs.wasNull() ? null : val;
    }

    private static Double getNullableDouble(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        double val = rs.getDouble(col);
        return rs.wasNull() ? null : val;
    }

    private record VendorScaleDecision(String vendor, double factor, String detectedScale) {
    }

    private record CellTsKey(String cellId, OffsetDateTime ts) {
    }

    private record LateUpsertItem(KpiStagingRow row, Double prbUtilPct) {
    }

    private record CellCounterRow(OffsetDateTime ts, Long dlBytesTotal, long currentDelta) {
    }

    private record DeltaUpdate(OffsetDateTime ts, long delta) {
    }

    public record LateApplySummary(
            long insertedCount,
            long replacedCount,
            long ignoredCount,
            List<String> affectedCells,
            long cleanReadings
    ) {
    }
}
