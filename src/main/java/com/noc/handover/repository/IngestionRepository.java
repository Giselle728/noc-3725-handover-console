package com.noc.handover.repository;

import com.noc.handover.model.CellRecord;
import com.noc.handover.model.KpiStagingRow;
import com.noc.handover.model.MaintenanceRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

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
                (PreparedStatement ps, KpiStagingRow row) -> {
                    ps.setLong(1, row.ingestSeq());
                    ps.setObject(2, row.ts());
                    ps.setString(3, row.cellId());
                    setNullableLong(ps, 4, row.dlBytesTotal());
                    setNullableDouble(ps, 5, row.prbUtil());
                    setNullableInt(ps, 6, row.rrcConn());
                    setNullableInt(ps, 7, row.dropCalls());
                    setNullableInt(ps, 8, row.callAttempts());
                    setNullableInt(ps, 9, row.availSec());
                });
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

    private static Double getNullableDouble(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        double val = rs.getDouble(col);
        return rs.wasNull() ? null : val;
    }

    private record VendorScaleDecision(String vendor, double factor, String detectedScale) {
    }
}
