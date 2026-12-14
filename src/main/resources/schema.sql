CREATE TABLE IF NOT EXISTS cells_staging (
    cell_id VARCHAR(64) NOT NULL,
    site_id VARCHAR(64) NOT NULL,
    cluster VARCHAR(64) NOT NULL,
    vendor VARCHAR(32) NOT NULL,
    band_mhz INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    decommissioned_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE IF NOT EXISTS cells (
    cell_id VARCHAR(64) PRIMARY KEY,
    site_id VARCHAR(64) NOT NULL,
    cluster VARCHAR(64) NOT NULL,
    vendor VARCHAR(32) NOT NULL,
    band_mhz INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    decommissioned_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE IF NOT EXISTS maintenance_staging (
    ticket VARCHAR(64) NOT NULL,
    site_id VARCHAR(64) NOT NULL,
    activity VARCHAR(128) NOT NULL,
    start_ist TIMESTAMP NOT NULL,
    end_ist TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS maintenance_windows (
    ticket VARCHAR(64) PRIMARY KEY,
    site_id VARCHAR(64) NOT NULL,
    activity VARCHAR(128) NOT NULL,
    start_ist TIMESTAMP NOT NULL,
    end_ist TIMESTAMP NOT NULL
);

-- Intentionally created without secondary indexes so parallel worker batch inserts
-- do not contend on index locks. Index (cell_id, ts, ingest_seq) is created post-load.
CREATE TABLE IF NOT EXISTS kpi_staging (
    ingest_seq BIGINT NOT NULL,
    ts TIMESTAMP WITH TIME ZONE NOT NULL,
    cell_id VARCHAR(64) NOT NULL,
    dl_bytes_total BIGINT,
    prb_util DOUBLE,
    rrc_conn INT,
    drop_calls INT,
    call_attempts INT,
    avail_sec INT
);

CREATE TABLE IF NOT EXISTS kpi_clean (
    cell_id VARCHAR(64) NOT NULL,
    ts TIMESTAMP WITH TIME ZONE NOT NULL,
    ingest_seq BIGINT NOT NULL,
    dl_bytes_total BIGINT,
    dl_bytes_delta BIGINT NOT NULL,
    prb_util_raw DOUBLE,
    prb_util_pct DOUBLE,
    rrc_conn INT,
    drop_calls INT,
    call_attempts INT,
    avail_sec INT,
    PRIMARY KEY (cell_id, ts)
);

CREATE TABLE IF NOT EXISTS vendor_prb_scale (
    vendor VARCHAR(32) PRIMARY KEY,
    scale_factor DOUBLE NOT NULL,
    detected_scale VARCHAR(16) NOT NULL
);

CREATE TABLE IF NOT EXISTS site_incidents (
    incident_id VARCHAR(64) PRIMARY KEY,
    site_id VARCHAR(64) NOT NULL,
    cluster VARCHAR(64) NOT NULL,
    vendor VARCHAR(32) NOT NULL,
    start_ts TIMESTAMP WITH TIME ZONE NOT NULL,
    end_ts TIMESTAMP WITH TIME ZONE NOT NULL,
    duration_minutes BIGINT NOT NULL,
    classification VARCHAR(16) NOT NULL,
    maintenance_ticket VARCHAR(64),
    maintenance_activity VARCHAR(128)
);

CREATE TABLE IF NOT EXISTS cell_incidents (
    incident_id VARCHAR(64) PRIMARY KEY,
    site_incident_id VARCHAR(64) NOT NULL,
    cell_id VARCHAR(64) NOT NULL,
    site_id VARCHAR(64) NOT NULL,
    cluster VARCHAR(64) NOT NULL,
    vendor VARCHAR(32) NOT NULL,
    start_ts TIMESTAMP WITH TIME ZONE NOT NULL,
    end_ts TIMESTAMP WITH TIME ZONE NOT NULL,
    duration_minutes BIGINT NOT NULL,
    down_intervals INT NOT NULL,
    CONSTRAINT fk_cell_incident_site
        FOREIGN KEY (site_incident_id) REFERENCES site_incidents (incident_id)
        ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS sleeping_cells (
    cell_id VARCHAR(64) PRIMARY KEY,
    site_id VARCHAR(64) NOT NULL,
    cluster VARCHAR(64) NOT NULL,
    vendor VARCHAR(32) NOT NULL,
    day1_traffic_gb DOUBLE NOT NULL,
    day2_traffic_gb DOUBLE NOT NULL,
    traffic_change_pct DOUBLE NOT NULL,
    day1_avg_mb_per_interval DOUBLE NOT NULL,
    busy_zero_intervals INT NOT NULL,
    total_available_zero_intervals INT NOT NULL,
    max_consecutive_zero_intervals INT NOT NULL,
    missing_day2_intervals INT NOT NULL,
    available_intervals_analyzed INT NOT NULL,
    day1_available_intervals INT NOT NULL,
    day2_available_intervals INT NOT NULL,
    zero_window_start TIMESTAMP WITH TIME ZONE,
    zero_window_end TIMESTAMP WITH TIME ZONE,
    confidence VARCHAR(16) NOT NULL,
    confidence_rules VARCHAR(512) NOT NULL,
    detection_reason VARCHAR(512) NOT NULL,
    evidence VARCHAR(512) NOT NULL
);

CREATE TABLE IF NOT EXISTS sleeping_cell_streaks (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    cell_id VARCHAR(64) NOT NULL,
    start_ts TIMESTAMP WITH TIME ZONE NOT NULL,
    end_ts TIMESTAMP WITH TIME ZONE NOT NULL,
    interval_count INT NOT NULL,
    duration_minutes BIGINT NOT NULL,
    CONSTRAINT fk_streak_sleeping_cell
        FOREIGN KEY (cell_id) REFERENCES sleeping_cells (cell_id)
        ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS kpi_late_staging (
    ingest_seq BIGINT NOT NULL,
    ts TIMESTAMP WITH TIME ZONE NOT NULL,
    cell_id VARCHAR(64) NOT NULL,
    dl_bytes_total BIGINT,
    prb_util DOUBLE,
    rrc_conn INT,
    drop_calls INT,
    call_attempts INT,
    avail_sec INT
);
