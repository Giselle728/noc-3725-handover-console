package com.noc.handover.repository;

import com.noc.handover.model.AnalyticsSummary;
import com.noc.handover.model.VendorPrbStats;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * JDBC repository computing clean KPI analytics summaries from H2.
 */
@Repository
public class AnalyticsRepository {

    private final JdbcTemplate jdbcTemplate;

    public AnalyticsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public AnalyticsSummary getSummary() {
        SummaryTotals totals = jdbcTemplate.queryForObject("""
                SELECT
                    COUNT(*) AS clean_readings,
                    COALESCE(CAST(SUM(dl_bytes_delta) AS DOUBLE), 0.0) / 1000000000.0 AS total_traffic_gb,
                    AVG(prb_util_pct) AS mean_prb_pct
                FROM kpi_clean
                """, (rs, rowNum) -> new SummaryTotals(
                rs.getLong("clean_readings"),
                rs.getDouble("total_traffic_gb"),
                getNullableDouble(rs, "mean_prb_pct")
        ));

        List<VendorPrbStats> vendorStats = jdbcTemplate.query("""
                SELECT
                    c.vendor,
                    COUNT(k.prb_util_raw) AS non_null_count,
                    COUNT(*) - COUNT(k.prb_util_raw) AS null_count,
                    MIN(k.prb_util_raw) AS raw_min,
                    MAX(k.prb_util_raw) AS raw_max,
                    PERCENTILE_CONT(0.50) WITHIN GROUP (ORDER BY k.prb_util_raw) AS raw_p50,
                    PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY k.prb_util_raw) AS raw_p95,
                    AVG(k.prb_util_pct) AS normalized_mean,
                    MAX(COALESCE(vs.detected_scale, 'UNKNOWN')) AS detected_scale
                FROM kpi_clean k
                JOIN cells c ON c.cell_id = k.cell_id
                LEFT JOIN vendor_prb_scale vs ON vs.vendor = c.vendor
                GROUP BY c.vendor
                ORDER BY c.vendor
                """, (rs, rowNum) -> new VendorPrbStats(
                rs.getString("vendor"),
                rs.getLong("non_null_count"),
                rs.getLong("null_count"),
                getNullableDouble(rs, "raw_min"),
                getNullableDouble(rs, "raw_max"),
                getNullableDouble(rs, "raw_p50"),
                getNullableDouble(rs, "raw_p95"),
                getNullableDouble(rs, "normalized_mean"),
                rs.getString("detected_scale")
        ));

        if (totals == null) {
            return new AnalyticsSummary(0L, 0.0, null, List.of());
        }
        return new AnalyticsSummary(
                totals.cleanReadings(),
                totals.totalTrafficGb(),
                totals.meanPrbPercent(),
                vendorStats
        );
    }

    private static Double getNullableDouble(ResultSet rs, String col) throws SQLException {
        double value = rs.getDouble(col);
        return rs.wasNull() ? null : value;
    }

    private record SummaryTotals(long cleanReadings, double totalTrafficGb, Double meanPrbPercent) {
    }
}
