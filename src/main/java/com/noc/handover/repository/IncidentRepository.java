package com.noc.handover.repository;

import com.noc.handover.model.CellAvailabilityReading;
import com.noc.handover.model.CellIncident;
import com.noc.handover.model.IncidentClassification;
import com.noc.handover.model.IncidentSummary;
import com.noc.handover.model.MaintenanceRecord;
import com.noc.handover.model.SiteIncident;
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
 * JDBC repository for reading clean availability telemetry and persisting/querying
 * detected cell-level and site-level outage incidents.
 */
@Repository
public class IncidentRepository {

    private static final String INSERT_SITE_INCIDENT_SQL = """
            INSERT INTO site_incidents (
                incident_id, site_id, cluster, vendor, start_ts, end_ts,
                duration_minutes, classification, maintenance_ticket, maintenance_activity
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_CELL_INCIDENT_SQL = """
            INSERT INTO cell_incidents (
                incident_id, site_incident_id, cell_id, site_id, cluster, vendor,
                start_ts, end_ts, duration_minutes, down_intervals
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public IncidentRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<CellAvailabilityReading> loadOrderedAvailabilityReadings() {
        return jdbcTemplate.query("""
                SELECT
                    k.cell_id,
                    c.site_id,
                    c.cluster,
                    c.vendor,
                    k.ts,
                    k.avail_sec
                FROM kpi_clean k
                JOIN cells c ON c.cell_id = k.cell_id
                ORDER BY k.cell_id ASC, k.ts ASC
                """, (rs, rowNum) -> {
            int availRaw = rs.getInt("avail_sec");
            Integer availSec = rs.wasNull() ? null : availRaw;
            return new CellAvailabilityReading(
                    rs.getString("cell_id"),
                    rs.getString("site_id"),
                    rs.getString("cluster"),
                    rs.getString("vendor"),
                    readInstant(rs, "ts"),
                    availSec
            );
        });
    }

    public List<MaintenanceRecord> loadMaintenanceWindows() {
        return jdbcTemplate.query("""
                SELECT ticket, site_id, activity, start_ist, end_ist
                FROM maintenance_windows
                ORDER BY site_id ASC, start_ist ASC
                """, (rs, rowNum) -> new MaintenanceRecord(
                rs.getString("ticket"),
                rs.getString("site_id"),
                rs.getString("activity"),
                rs.getTimestamp("start_ist").toLocalDateTime(),
                rs.getTimestamp("end_ist").toLocalDateTime()
        ));
    }

    public void replaceIncidents(List<SiteIncident> siteIncidents) {
        jdbcTemplate.update("DELETE FROM cell_incidents");
        jdbcTemplate.update("DELETE FROM site_incidents");

        if (siteIncidents.isEmpty()) {
            return;
        }

        jdbcTemplate.batchUpdate(INSERT_SITE_INCIDENT_SQL, siteIncidents, siteIncidents.size(),
                (PreparedStatement ps, SiteIncident inc) -> {
                    ps.setString(1, inc.incidentId());
                    ps.setString(2, inc.siteId());
                    ps.setString(3, inc.cluster());
                    ps.setString(4, inc.vendor());
                    ps.setObject(5, OffsetDateTime.ofInstant(inc.startTimestamp(), ZoneOffset.UTC));
                    ps.setObject(6, OffsetDateTime.ofInstant(inc.endTimestamp(), ZoneOffset.UTC));
                    ps.setLong(7, inc.durationMinutes());
                    ps.setString(8, inc.classification().name());
                    if (inc.maintenanceTicket() == null) {
                        ps.setNull(9, Types.VARCHAR);
                    } else {
                        ps.setString(9, inc.maintenanceTicket());
                    }
                    if (inc.maintenanceActivity() == null) {
                        ps.setNull(10, Types.VARCHAR);
                    } else {
                        ps.setString(10, inc.maintenanceActivity());
                    }
                });

        List<CellIncidentRow> cellRows = new ArrayList<>();
        for (SiteIncident siteInc : siteIncidents) {
            for (CellIncident cellInc : siteInc.cellIncidents()) {
                cellRows.add(new CellIncidentRow(siteInc.incidentId(), cellInc));
            }
        }

        if (!cellRows.isEmpty()) {
            jdbcTemplate.batchUpdate(INSERT_CELL_INCIDENT_SQL, cellRows, cellRows.size(),
                    (PreparedStatement ps, CellIncidentRow row) -> {
                        CellIncident c = row.cellIncident();
                        ps.setString(1, c.incidentId());
                        ps.setString(2, row.siteIncidentId());
                        ps.setString(3, c.cellId());
                        ps.setString(4, c.siteId());
                        ps.setString(5, c.cluster());
                        ps.setString(6, c.vendor());
                        ps.setObject(7, OffsetDateTime.ofInstant(c.startTimestamp(), ZoneOffset.UTC));
                        ps.setObject(8, OffsetDateTime.ofInstant(c.endTimestamp(), ZoneOffset.UTC));
                        ps.setLong(9, c.durationMinutes());
                        ps.setInt(10, c.downIntervalCount());
                    });
        }
    }

    public List<SiteIncident> findIncidents(
            String cluster,
            String site,
            String vendor,
            IncidentClassification classification
    ) {
        FilterClause filter = buildFilterClause(cluster, site, vendor, classification, "s");

        String siteSql = """
                SELECT
                    s.incident_id, s.site_id, s.cluster, s.vendor, s.start_ts, s.end_ts,
                    s.duration_minutes, s.classification, s.maintenance_ticket, s.maintenance_activity
                FROM site_incidents s
                """ + filter.whereSql() + " ORDER BY s.start_ts ASC, s.site_id ASC";

        List<SiteRow> siteRows = jdbcTemplate.query(
                siteSql,
                (rs, rowNum) -> new SiteRow(
                        rs.getString("incident_id"),
                        rs.getString("site_id"),
                        rs.getString("cluster"),
                        rs.getString("vendor"),
                        readInstant(rs, "start_ts"),
                        readInstant(rs, "end_ts"),
                        rs.getLong("duration_minutes"),
                        IncidentClassification.valueOf(rs.getString("classification")),
                        rs.getString("maintenance_ticket"),
                        rs.getString("maintenance_activity")
                ),
                filter.args().toArray()
        );

        if (siteRows.isEmpty()) {
            return List.of();
        }

        String cellSql = """
                SELECT
                    c.incident_id, c.site_incident_id, c.cell_id, c.site_id, c.cluster, c.vendor,
                    c.start_ts, c.end_ts, c.duration_minutes, c.down_intervals
                FROM cell_incidents c
                JOIN site_incidents s ON s.incident_id = c.site_incident_id
                """ + filter.whereSql() + " ORDER BY c.start_ts ASC, c.cell_id ASC";

        Map<String, List<CellIncident>> cellsBySiteIncident = new LinkedHashMap<>();
        jdbcTemplate.query(cellSql, rs -> {
            String siteIncidentId = rs.getString("site_incident_id");
            CellIncident cellIncident = new CellIncident(
                    rs.getString("incident_id"),
                    rs.getString("cell_id"),
                    rs.getString("site_id"),
                    rs.getString("cluster"),
                    rs.getString("vendor"),
                    readInstant(rs, "start_ts"),
                    readInstant(rs, "end_ts"),
                    rs.getLong("duration_minutes"),
                    rs.getInt("down_intervals")
            );
            cellsBySiteIncident.computeIfAbsent(siteIncidentId, k -> new ArrayList<>()).add(cellIncident);
        }, filter.args().toArray());

        List<SiteIncident> results = new ArrayList<>(siteRows.size());
        for (SiteRow sr : siteRows) {
            List<CellIncident> cellIncidents = cellsBySiteIncident.getOrDefault(sr.incidentId(), List.of());
            List<String> affectedCellIds = cellIncidents.stream()
                    .map(CellIncident::cellId)
                    .distinct()
                    .sorted()
                    .toList();
            results.add(new SiteIncident(
                    sr.incidentId(),
                    sr.siteId(),
                    sr.cluster(),
                    sr.vendor(),
                    sr.startTs(),
                    sr.endTs(),
                    sr.durationMinutes(),
                    sr.classification(),
                    sr.maintenanceTicket(),
                    sr.maintenanceActivity(),
                    affectedCellIds,
                    cellIncidents
            ));
        }
        return results;
    }

    public IncidentSummary getSummary(
            String cluster,
            String site,
            String vendor,
            IncidentClassification classification
    ) {
        FilterClause filter = buildFilterClause(cluster, site, vendor, classification, "s");

        String summarySql = """
                SELECT
                    COUNT(*) AS total_incidents,
                    COALESCE(SUM(CASE WHEN s.classification = 'PLANNED' THEN 1 ELSE 0 END), 0) AS planned_incidents,
                    COALESCE(SUM(CASE WHEN s.classification = 'UNPLANNED' THEN 1 ELSE 0 END), 0) AS unplanned_incidents
                FROM site_incidents s
                """ + filter.whereSql();

        IncidentSummary siteCounts = jdbcTemplate.queryForObject(
                summarySql,
                (rs, rowNum) -> new IncidentSummary(
                        rs.getLong("total_incidents"),
                        rs.getLong("planned_incidents"),
                        rs.getLong("unplanned_incidents"),
                        0L
                ),
                filter.args().toArray()
        );

        String cellCountSql = """
                SELECT COUNT(*)
                FROM cell_incidents c
                JOIN site_incidents s ON s.incident_id = c.site_incident_id
                """ + filter.whereSql();

        Long cellCount = jdbcTemplate.queryForObject(cellCountSql, Long.class, filter.args().toArray());

        if (siteCounts == null) {
            return new IncidentSummary(0L, 0L, 0L, 0L);
        }
        return new IncidentSummary(
                siteCounts.totalIncidents(),
                siteCounts.plannedIncidents(),
                siteCounts.unplannedIncidents(),
                cellCount != null ? cellCount : 0L
        );
    }

    private static FilterClause buildFilterClause(
            String cluster,
            String site,
            String vendor,
            IncidentClassification classification,
            String alias
    ) {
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
        if (classification != null) {
            conditions.add(alias + ".classification = ?");
            args.add(classification.name());
        }

        String whereSql = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        return new FilterClause(whereSql, args);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static Instant readInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt != null ? odt.toInstant() : null;
    }

    private record FilterClause(String whereSql, List<Object> args) {
    }

    private record CellIncidentRow(String siteIncidentId, CellIncident cellIncident) {
    }

    private record SiteRow(
            String incidentId,
            String siteId,
            String cluster,
            String vendor,
            Instant startTs,
            Instant endTs,
            long durationMinutes,
            IncidentClassification classification,
            String maintenanceTicket,
            String maintenanceActivity
    ) {
    }
}
