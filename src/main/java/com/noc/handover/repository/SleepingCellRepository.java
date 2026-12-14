package com.noc.handover.repository;

import com.noc.handover.model.CellTrafficReading;
import com.noc.handover.model.SleepingCellConfidence;
import com.noc.handover.model.SleepingCellStreak;
import com.noc.handover.model.SleepingCellSummary;
import com.noc.handover.model.SleepingCellSuspect;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JDBC repository for loading clean traffic readings and persisting/querying sleeping-cell suspects and streaks.
 */
@Repository
public class SleepingCellRepository {

    private static final String INSERT_SUSPECT_SQL = """
            INSERT INTO sleeping_cells (
                cell_id, site_id, cluster, vendor,
                day1_traffic_gb, day2_traffic_gb, traffic_change_pct, day1_avg_mb_per_interval,
                busy_zero_intervals, total_available_zero_intervals, max_consecutive_zero_intervals,
                missing_day2_intervals, available_intervals_analyzed, day1_available_intervals,
                day2_available_intervals, zero_window_start, zero_window_end,
                confidence, confidence_rules, detection_reason, evidence
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_STREAK_SQL = """
            INSERT INTO sleeping_cell_streaks (
                cell_id, start_ts, end_ts, interval_count, duration_minutes
            ) VALUES (?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public SleepingCellRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<CellTrafficReading> loadOrderedTrafficReadings() {
        return jdbcTemplate.query("""
                SELECT
                    k.cell_id,
                    c.site_id,
                    c.cluster,
                    c.vendor,
                    c.status,
                    k.ts,
                    k.dl_bytes_delta,
                    k.avail_sec,
                    k.rrc_conn,
                    k.call_attempts
                FROM kpi_clean k
                JOIN cells c ON c.cell_id = k.cell_id
                ORDER BY k.cell_id ASC, k.ts ASC
                """, (rs, rowNum) -> new CellTrafficReading(
                rs.getString("cell_id"),
                rs.getString("site_id"),
                rs.getString("cluster"),
                rs.getString("vendor"),
                rs.getString("status"),
                readInstant(rs, "ts"),
                rs.getLong("dl_bytes_delta"),
                readNullableInt(rs, "avail_sec"),
                readNullableInt(rs, "rrc_conn"),
                readNullableInt(rs, "call_attempts")
        ));
    }

    public void replaceSuspects(List<SleepingCellSuspect> suspects) {
        jdbcTemplate.update("DELETE FROM sleeping_cell_streaks");
        jdbcTemplate.update("DELETE FROM sleeping_cells");
        if (suspects.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_SUSPECT_SQL, suspects, suspects.size(),
                (PreparedStatement ps, SleepingCellSuspect s) -> {
                    ps.setString(1, s.cellId());
                    ps.setString(2, s.siteId());
                    ps.setString(3, s.cluster());
                    ps.setString(4, s.vendor());
                    ps.setDouble(5, s.day1TrafficGb());
                    ps.setDouble(6, s.day2TrafficGb());
                    ps.setDouble(7, s.trafficChangePercent());
                    ps.setDouble(8, s.day1AvgMbPerInterval());
                    ps.setInt(9, s.busyZeroIntervals());
                    ps.setInt(10, s.totalAvailableZeroIntervals());
                    ps.setInt(11, s.maxConsecutiveZeroIntervals());
                    ps.setInt(12, s.missingDay2Intervals());
                    ps.setInt(13, s.availableIntervalsAnalyzed());
                    ps.setInt(14, s.day1AvailableIntervals());
                    ps.setInt(15, s.day2AvailableIntervals());
                    setNullableInstant(ps, 16, s.zeroWindowStart());
                    setNullableInstant(ps, 17, s.zeroWindowEnd());
                    ps.setString(18, s.confidence().name());
                    ps.setString(19, s.confidenceRules());
                    ps.setString(20, s.detectionReason());
                    ps.setString(21, s.evidence());
                });

        List<StreakRow> streakRows = new ArrayList<>();
        for (SleepingCellSuspect suspect : suspects) {
            for (SleepingCellStreak streak : suspect.streaks()) {
                streakRows.add(new StreakRow(suspect.cellId(), streak));
            }
        }
        if (!streakRows.isEmpty()) {
            jdbcTemplate.batchUpdate(INSERT_STREAK_SQL, streakRows, streakRows.size(),
                    (PreparedStatement ps, StreakRow row) -> {
                        SleepingCellStreak st = row.streak();
                        ps.setString(1, row.cellId());
                        ps.setObject(2, OffsetDateTime.ofInstant(st.startTimestamp(), ZoneOffset.UTC));
                        ps.setObject(3, OffsetDateTime.ofInstant(st.endTimestamp(), ZoneOffset.UTC));
                        ps.setInt(4, st.intervalCount());
                        ps.setLong(5, st.durationMinutes());
                    });
        }
    }

    public List<SleepingCellSuspect> findSuspects(String cluster, String site, String vendor) {
        FilterClause filter = buildFilterClause(cluster, site, vendor, "sc");
        String sql = """
                SELECT
                    sc.cell_id, sc.site_id, sc.cluster, sc.vendor,
                    sc.day1_traffic_gb, sc.day2_traffic_gb, sc.traffic_change_pct, sc.day1_avg_mb_per_interval,
                    sc.busy_zero_intervals, sc.total_available_zero_intervals, sc.max_consecutive_zero_intervals,
                    sc.missing_day2_intervals, sc.available_intervals_analyzed, sc.day1_available_intervals,
                    sc.day2_available_intervals, sc.zero_window_start, sc.zero_window_end,
                    sc.confidence, sc.confidence_rules, sc.detection_reason, sc.evidence
                FROM sleeping_cells sc
                """ + filter.whereSql() + " ORDER BY sc.busy_zero_intervals DESC, sc.traffic_change_pct ASC, sc.cell_id ASC";

        List<SuspectRow> rows = jdbcTemplate.query(sql, (rs, rowNum) -> new SuspectRow(
                rs.getString("cell_id"),
                rs.getString("site_id"),
                rs.getString("cluster"),
                rs.getString("vendor"),
                rs.getDouble("day1_traffic_gb"),
                rs.getDouble("day2_traffic_gb"),
                rs.getDouble("traffic_change_pct"),
                rs.getDouble("day1_avg_mb_per_interval"),
                rs.getInt("busy_zero_intervals"),
                rs.getInt("total_available_zero_intervals"),
                rs.getInt("max_consecutive_zero_intervals"),
                rs.getInt("missing_day2_intervals"),
                rs.getInt("available_intervals_analyzed"),
                rs.getInt("day1_available_intervals"),
                rs.getInt("day2_available_intervals"),
                readInstant(rs, "zero_window_start"),
                readInstant(rs, "zero_window_end"),
                SleepingCellConfidence.valueOf(rs.getString("confidence")),
                rs.getString("confidence_rules"),
                rs.getString("detection_reason"),
                rs.getString("evidence")
        ), filter.args().toArray());

        if (rows.isEmpty()) {
            return List.of();
        }

        String streakSql = """
                SELECT st.cell_id, st.start_ts, st.end_ts, st.interval_count, st.duration_minutes
                FROM sleeping_cell_streaks st
                JOIN sleeping_cells sc ON sc.cell_id = st.cell_id
                """ + filter.whereSql() + " ORDER BY st.cell_id ASC, st.start_ts ASC";

        Map<String, List<SleepingCellStreak>> streaksByCell = new LinkedHashMap<>();
        jdbcTemplate.query(streakSql, rs -> {
            String cellId = rs.getString("cell_id");
            streaksByCell.computeIfAbsent(cellId, k -> new ArrayList<>()).add(new SleepingCellStreak(
                    readInstant(rs, "start_ts"),
                    readInstant(rs, "end_ts"),
                    rs.getInt("interval_count"),
                    rs.getLong("duration_minutes")
            ));
        }, filter.args().toArray());

        List<SleepingCellSuspect> suspects = new ArrayList<>(rows.size());
        for (SuspectRow r : rows) {
            suspects.add(new SleepingCellSuspect(
                    r.cellId(), r.siteId(), r.cluster(), r.vendor(),
                    r.day1TrafficGb(), r.day2TrafficGb(), r.trafficChangePercent(), r.day1AvgMbPerInterval(),
                    r.busyZeroIntervals(), r.totalAvailableZeroIntervals(), r.maxConsecutiveZeroIntervals(),
                    r.missingDay2Intervals(), r.availableIntervalsAnalyzed(), r.day1AvailableIntervals(),
                    r.day2AvailableIntervals(), r.zeroWindowStart(), r.zeroWindowEnd(),
                    r.confidence(), r.confidenceRules(), r.detectionReason(), r.evidence(),
                    streaksByCell.getOrDefault(r.cellId(), List.of())
            ));
        }
        return suspects;
    }

    public SleepingCellSummary getSummary(String cluster, String site, String vendor) {
        FilterClause filter = buildFilterClause(cluster, site, vendor, "sc");
        String sql = """
                SELECT
                    COUNT(*) AS total_suspects,
                    COALESCE(SUM(CASE WHEN sc.confidence = 'HIGH' THEN 1 ELSE 0 END), 0) AS high_count,
                    COALESCE(SUM(CASE WHEN sc.confidence = 'MEDIUM' THEN 1 ELSE 0 END), 0) AS medium_count,
                    AVG(sc.traffic_change_pct) AS avg_change_pct,
                    COALESCE(SUM(sc.busy_zero_intervals), 0) AS total_busy_zero
                FROM sleeping_cells sc
                """ + filter.whereSql();

        SummaryRow summary = jdbcTemplate.queryForObject(sql, (rs, rowNum) -> {
            double avgRaw = rs.getDouble("avg_change_pct");
            Double avgPct = rs.wasNull() ? null : avgRaw;
            return new SummaryRow(
                    rs.getLong("total_suspects"),
                    rs.getLong("high_count"),
                    rs.getLong("medium_count"),
                    avgPct,
                    rs.getLong("total_busy_zero")
            );
        }, filter.args().toArray());

        Map<String, Long> vendorBreakdown = new LinkedHashMap<>();
        String vendorSql = "SELECT sc.vendor, COUNT(*) AS cnt FROM sleeping_cells sc"
                + filter.whereSql() + " GROUP BY sc.vendor ORDER BY sc.vendor ASC";
        jdbcTemplate.query(vendorSql, rs -> {
            vendorBreakdown.put(rs.getString("vendor"), rs.getLong("cnt"));
        }, filter.args().toArray());

        if (summary == null) {
            return new SleepingCellSummary(0L, 0L, 0L, null, 0L, Map.of());
        }
        return new SleepingCellSummary(
                summary.totalSuspects(),
                summary.highCount(),
                summary.mediumCount(),
                summary.avgChangePct(),
                summary.totalBusyZero(),
                vendorBreakdown
        );
    }

    private static FilterClause buildFilterClause(String cluster, String site, String vendor, String alias) {
        List<String> conditions = new ArrayList<>();
        List<Object> args = new ArrayList<>();

        if (hasText(cluster)) {
            conditions.add("UPPER(" + alias + ".cluster) = UPPER(?)");
            args.add(cluster.trim());
        }
        if (hasText(site)) {
            conditions.add("UPPER(" + alias + ".site_id) = UPPER(?)");
            args.add(site.trim());
        }
        if (hasText(vendor)) {
            conditions.add("UPPER(" + alias + ".vendor) = UPPER(?)");
            args.add(vendor.trim());
        }
        String whereSql = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        return new FilterClause(whereSql, args);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static Integer readNullableInt(ResultSet rs, String col) throws SQLException {
        int val = rs.getInt(col);
        return rs.wasNull() ? null : val;
    }

    private static Instant readInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt != null ? odt.toInstant() : null;
    }

    private static void setNullableInstant(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setObject(index, OffsetDateTime.ofInstant(value, ZoneOffset.UTC));
        }
    }

    private record FilterClause(String whereSql, List<Object> args) {
    }

    private record StreakRow(String cellId, SleepingCellStreak streak) {
    }

    private record SuspectRow(
            String cellId,
            String siteId,
            String cluster,
            String vendor,
            double day1TrafficGb,
            double day2TrafficGb,
            double trafficChangePercent,
            double day1AvgMbPerInterval,
            int busyZeroIntervals,
            int totalAvailableZeroIntervals,
            int maxConsecutiveZeroIntervals,
            int missingDay2Intervals,
            int availableIntervalsAnalyzed,
            int day1AvailableIntervals,
            int day2AvailableIntervals,
            Instant zeroWindowStart,
            Instant zeroWindowEnd,
            SleepingCellConfidence confidence,
            String confidenceRules,
            String detectionReason,
            String evidence
    ) {
    }

    private record SummaryRow(
            long totalSuspects,
            long highCount,
            long mediumCount,
            Double avgChangePct,
            long totalBusyZero
    ) {
    }
}
