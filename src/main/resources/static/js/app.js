/**
 * NOC-3725 Night Shift Handover Console
 * Grafana / Datadog-inspired telemetry & investigation frontend.
 */

const STORAGE_KEYS = {
  cellsAnalyzed: "noc3725.cellsAnalyzed",
  lateResult: "noc3725.lateResult",
};

const state = {
  handoverRef: "NOC-3725",
  health: null,
  pipelineStatus: null,
  analyticsSummary: null,
  incidentsAll: [],
  incidentsFiltered: [],
  incidentsSummary: null,
  sleepingAll: [],
  sleepingFiltered: [],
  sleepingSummary: null,
  cellsAnalyzed: readSessionNumber(STORAGE_KEYS.cellsAnalyzed),
  lateResult: readSessionJson(STORAGE_KEYS.lateResult),
  activeTab: "incidents",
  selectedIncidentId: null,
  selectedSleepingCellId: null,
  isRunning: false,
  filters: {
    search: "",
    cluster: "",
    vendor: "",
    site: "",
    classification: "",
  },
  charts: {
    networkHealth: null,
    trafficTrend: null,
    prbDist: null,
    availabilityTimeline: null,
    incidentTimeline: null,
    clusterComparison: null,
    vendorComparison: null,
    inspectorMini: null,
  },
};

const PALETTE = {
  cyan: "#22d3ee",
  cyanSoft: "rgba(34, 211, 238, 0.22)",
  teal: "#14b8a6",
  tealSoft: "rgba(20, 184, 166, 0.22)",
  amber: "#f59e0b",
  amberSoft: "rgba(245, 158, 11, 0.25)",
  red: "#f43f5e",
  redSoft: "rgba(244, 63, 94, 0.28)",
  indigo: "#818cf8",
  indigoSoft: "rgba(129, 140, 248, 0.22)",
  slate: "#64748b",
  slateSoft: "rgba(100, 116, 139, 0.25)",
  grid: "rgba(148, 163, 184, 0.10)",
  tick: "#94a3b8",
  text: "#e2e8f0",
};

const el = {};

document.addEventListener("DOMContentLoaded", () => {
  cacheElements();
  configureChartDefaults();
  bindEvents();
  bootstrap();
});

function readSessionNumber(key) {
  try {
    const raw = sessionStorage.getItem(key);
    if (!raw) return null;
    const num = Number(raw);
    return Number.isFinite(num) ? num : null;
  } catch {
    return null;
  }
}

function readSessionJson(key) {
  try {
    const raw = sessionStorage.getItem(key);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

function writeSessionValue(key, value) {
  try {
    if (value === null || value === undefined) {
      sessionStorage.removeItem(key);
    } else {
      sessionStorage.setItem(key, typeof value === "string" ? value : JSON.stringify(value));
    }
  } catch {
    // Ignore sessionStorage restrictions in private/headless contexts.
  }
}

function cacheElements() {
  const ids = [
    "nav-handover-ref",
    "health-chip",
    "health-chip-text",
    "pipeline-chip",
    "pipeline-chip-text",
    "last-analysis-ts",
    "worker-count",
    "ingest-late-btn",
    "run-analysis-btn",
    "print-meta",
    "global-banner",
    "global-banner-text",
    "banner-close-btn",
    "cluster-overview-grid",
    "clear-cluster-quick-btn",
    "health-viz-sub",
    "health-db-tag",
    "network-health-chart",
    "exec-state",
    "exec-raw",
    "exec-clean",
    "exec-duration",
    "exec-throughput",
    "kpi-cells-pill",
    "kpi-total-cells",
    "spark-cells",
    "kpi-total-cells-sub",
    "kpi-readings-pill",
    "kpi-readings",
    "spark-readings",
    "kpi-readings-sub",
    "kpi-incidents-pill",
    "kpi-incidents",
    "spark-incidents",
    "kpi-incidents-sub",
    "kpi-unplanned-pill",
    "kpi-unplanned",
    "spark-unplanned",
    "kpi-unplanned-sub",
    "kpi-sleeping-pill",
    "kpi-sleeping",
    "spark-sleeping",
    "kpi-sleeping-sub",
    "kpi-prb-pill",
    "kpi-prb",
    "spark-prb",
    "kpi-prb-sub",
    "kpi-traffic-pill",
    "kpi-traffic",
    "spark-traffic",
    "kpi-traffic-sub",
    "kpi-perf-pill",
    "kpi-throughput",
    "spark-throughput",
    "kpi-throughput-sub",
    "traffic-trend-chart",
    "traffic-chart-empty",
    "prb-dist-chart",
    "prb-chart-empty",
    "availability-timeline-chart",
    "avail-chart-empty",
    "incident-timeline-chart",
    "incident-timeline-empty",
    "tab-incidents",
    "tab-incidents-count",
    "tab-sleeping",
    "tab-sleeping-count",
    "export-incidents-btn",
    "export-sleeping-btn",
    "search-input",
    "filter-cluster",
    "filter-vendor",
    "filter-site",
    "filter-classification",
    "clear-filters-btn",
    "active-filters-bar",
    "left-table-container",
    "left-state-box",
    "incidents-table",
    "incidents-tbody",
    "sleeping-table",
    "sleeping-tbody",
    "inspector-kicker",
    "inspector-title",
    "inspector-badges",
    "inspector-empty",
    "inspector-content",
    "cluster-comparison-chart",
    "cluster-chart-empty",
    "vendor-comparison-chart",
    "vendor-chart-empty",
    "vendor-stats-table-wrap",
    "summary-ref",
    "summary-status-tag",
    "copy-handover-btn",
    "print-handover-btn",
    "handover-summary-body",
    "footer-ref",
  ];
  for (const id of ids) {
    el[id] = document.getElementById(id);
  }
}

function configureChartDefaults() {
  if (typeof Chart === "undefined") return;
  Chart.defaults.color = PALETTE.tick;
  Chart.defaults.borderColor = PALETTE.grid;
  Chart.defaults.font.family = "'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif";
  Chart.defaults.font.size = 11;
  Chart.defaults.plugins.legend.labels.boxWidth = 10;
  Chart.defaults.plugins.legend.labels.boxHeight = 10;
  Chart.defaults.plugins.legend.labels.usePointStyle = true;
  Chart.defaults.plugins.tooltip.backgroundColor = "rgba(11, 18, 33, 0.96)";
  Chart.defaults.plugins.tooltip.borderColor = "rgba(34, 211, 238, 0.35)";
  Chart.defaults.plugins.tooltip.borderWidth = 1;
  Chart.defaults.plugins.tooltip.padding = 10;
  Chart.defaults.plugins.tooltip.titleFont = { size: 12, weight: "600" };
  Chart.defaults.plugins.tooltip.bodyFont = { size: 11 };
  Chart.defaults.animation = false;
}

function bindEvents() {
  el["run-analysis-btn"].addEventListener("click", handleRunAnalysis);
  el["ingest-late-btn"].addEventListener("click", handleIngestLate);
  el["banner-close-btn"].addEventListener("click", hideBanner);

  el["tab-incidents"].addEventListener("click", () => switchTab("incidents"));
  el["tab-sleeping"].addEventListener("click", () => switchTab("sleeping"));

  el["search-input"].addEventListener("input", () => {
    state.filters.search = el["search-input"].value.trim();
    applyLocalAndRenderTables();
  });

  el["filter-cluster"].addEventListener("change", () => {
    state.filters.cluster = el["filter-cluster"].value;
    refreshFilteredTables();
  });
  el["filter-vendor"].addEventListener("change", () => {
    state.filters.vendor = el["filter-vendor"].value;
    refreshFilteredTables();
  });
  let siteTimer = null;
  el["filter-site"].addEventListener("input", () => {
    clearTimeout(siteTimer);
    siteTimer = setTimeout(() => {
      state.filters.site = el["filter-site"].value.trim();
      refreshFilteredTables();
    }, 240);
  });
  el["filter-site"].addEventListener("change", () => {
    clearTimeout(siteTimer);
    state.filters.site = el["filter-site"].value.trim();
    refreshFilteredTables();
  });
  el["filter-classification"].addEventListener("change", () => {
    state.filters.classification = el["filter-classification"].value;
    refreshFilteredTables();
  });

  el["clear-filters-btn"].addEventListener("click", clearAllFilters);
  el["clear-cluster-quick-btn"].addEventListener("click", clearAllFilters);

  el["export-incidents-btn"].addEventListener("click", exportIncidentsCsv);
  el["export-sleeping-btn"].addEventListener("click", exportSleepingCsv);

  el["copy-handover-btn"].addEventListener("click", handleCopyHandoverSummary);
  el["print-handover-btn"].addEventListener("click", handlePrintHandover);
}

async function bootstrap() {
  setLeftState("loading", "Loading telemetry, incidents, and sleeping-cell snapshots from NOC-3725...");
  await loadDashboardData();
}

async function apiRequest(url, options = {}) {
  const response = await fetch(url, {
    headers: { Accept: "application/json", ...(options.headers || {}) },
    ...options,
  });

  let payload = null;
  try {
    payload = await response.json();
  } catch {
    if (!response.ok) {
      throw new Error(`HTTP ${response.status} from ${url}`);
    }
    throw new Error(`Invalid JSON payload from ${url}`);
  }

  if (payload && payload.handover_ref) {
    state.handoverRef = payload.handover_ref;
    syncHandoverRefLabels();
  }

  if (!response.ok || (payload && payload.status === "ERROR")) {
    const errMsg =
      payload?.error?.message ||
      payload?.data?.errorMessage ||
      `Request failed (${response.status})`;
    const code = payload?.error?.code ? `[${payload.error.code}] ` : "";
    throw new Error(`${code}${errMsg}`);
  }

  return payload;
}

function syncHandoverRefLabels() {
  const ref = state.handoverRef || "NOC-3725";
  if (el["nav-handover-ref"]) el["nav-handover-ref"].textContent = ref;
  if (el["summary-ref"]) el["summary-ref"].textContent = ref;
  if (el["footer-ref"]) el["footer-ref"].textContent = ref;
}

function showBanner(type, message) {
  el["global-banner"].className = `global-banner ${type}`;
  el["global-banner-text"].textContent = message;
  el["global-banner"].classList.remove("hidden");
}

function hideBanner() {
  el["global-banner"].classList.add("hidden");
}

function setActionButtonsDisabled(disabled, labelMode = null) {
  state.isRunning = disabled;
  el["run-analysis-btn"].disabled = disabled;
  el["ingest-late-btn"].disabled = disabled;
  if (labelMode === "pipeline") {
    el["run-analysis-btn"].textContent = "Running Pipeline...";
  } else if (labelMode === "late") {
    el["ingest-late-btn"].textContent = "Ingesting Late CSV...";
  } else {
    el["run-analysis-btn"].textContent = "Run Analysis";
    el["ingest-late-btn"].textContent = "Ingest Late CSV";
  }
}

async function handleRunAnalysis() {
  if (state.isRunning) return;
  hideBanner();
  const workers = Math.max(1, Number(el["worker-count"].value) || 4);
  setActionButtonsDisabled(true, "pipeline");

  try {
    showBanner("info", `Step 1/3: Streaming KPI CSV ingestion with ${workers} worker(s)...`);
    const pipelineRes = await apiRequest(`/api/pipeline/run?workers=${workers}`, { method: "POST" });
    state.pipelineStatus = pipelineRes.data;

    showBanner("info", "Step 2/3: Detecting 3-interval cell outages and site-level incidents...");
    await apiRequest("/api/incidents/detect", { method: "POST" });

    showBanner("info", "Step 3/3: Detecting Day 2 sleeping-cell suspects against Day 1 baselines...");
    const sleepingRes = await apiRequest("/api/sleeping-cells/detect", { method: "POST" });
    if (sleepingRes?.data && Number.isFinite(sleepingRes.data.cellsAnalyzed)) {
      state.cellsAnalyzed = sleepingRes.data.cellsAnalyzed;
      writeSessionValue(STORAGE_KEYS.cellsAnalyzed, String(state.cellsAnalyzed));
    }

    await loadDashboardData();
    const p = state.pipelineStatus;
    showBanner(
      "success",
      `Analysis complete (${p?.cleanReadings?.toLocaleString() ?? "?"} clean readings in ${p?.durationMs ?? "?"} ms, ${state.incidentsAll.length} site incidents, ${state.sleepingAll.length} sleeping suspects).`
    );
  } catch (err) {
    showBanner("error", `Analysis failed: ${err.message}`);
    await loadDashboardData().catch(() => {});
  } finally {
    setActionButtonsDisabled(false);
  }
}

async function handleIngestLate() {
  if (state.isRunning) return;
  hideBanner();
  setActionButtonsDisabled(true, "late");

  try {
    showBanner("info", "Ingesting data/kpi_late.csv with R1 deduplication and recomputing downstream analytics...");
    const res = await apiRequest("/api/pipeline/ingest-late", { method: "POST" });
    state.lateResult = res.data;
    writeSessionValue(STORAGE_KEYS.lateResult, state.lateResult);
    await loadDashboardData();
    const d = res.data || {};
    showBanner(
      "success",
      `Late CSV processed (${d.rawRowsRead ?? 0} rows: ${d.insertedCount ?? 0} inserted, ${d.replacedCount ?? 0} replaced, ${d.ignoredCount ?? 0} ignored in ${d.durationMs ?? 0} ms).`
    );
  } catch (err) {
    showBanner("error", `Late CSV ingestion failed: ${err.message}`);
  } finally {
    setActionButtonsDisabled(false);
  }
}

async function loadDashboardData() {
  try {
    const [healthRes, pipeRes, analyticsRes, incRes, incSumRes, sleepRes, sleepSumRes] = await Promise.all([
      apiRequest("/api/health"),
      apiRequest("/api/pipeline/status"),
      apiRequest("/api/analytics/summary"),
      apiRequest("/api/incidents"),
      apiRequest("/api/incidents/summary"),
      apiRequest("/api/sleeping-cells"),
      apiRequest("/api/sleeping-cells/summary"),
    ]);

    state.health = healthRes.data;
    state.pipelineStatus = pipeRes.data;
    state.analyticsSummary = analyticsRes.data;
    state.incidentsAll = Array.isArray(incRes.data) ? incRes.data : [];
    state.incidentsSummary = incSumRes.data;
    state.sleepingAll = Array.isArray(sleepRes.data) ? sleepRes.data : [];
    state.sleepingSummary = sleepSumRes.data;

    populateFilterDropdowns();
    await refreshFilteredTables(false);
    renderAll();
  } catch (err) {
    setLeftState("error", `Unable to load backend telemetry: ${err.message}`);
    showBanner("error", `Backend telemetry error: ${err.message}`);
  }
}

function buildFilterQuery({ includeClassification = true } = {}) {
  const params = new URLSearchParams();
  if (state.filters.cluster) params.set("cluster", state.filters.cluster);
  if (state.filters.vendor) params.set("vendor", state.filters.vendor);
  if (state.filters.site) params.set("site", state.filters.site);
  if (includeClassification && state.filters.classification) {
    params.set("classification", state.filters.classification);
  }
  const qs = params.toString();
  return qs ? `?${qs}` : "";
}

async function refreshFilteredTables(shouldRenderAll = true) {
  try {
    const incQuery = buildFilterQuery({ includeClassification: true });
    const sleepQuery = buildFilterQuery({ includeClassification: false });
    const [incRes, incSumRes, sleepRes, sleepSumRes] = await Promise.all([
      apiRequest(`/api/incidents${incQuery}`),
      apiRequest(`/api/incidents/summary${incQuery}`),
      apiRequest(`/api/sleeping-cells${sleepQuery}`),
      apiRequest(`/api/sleeping-cells/summary${sleepQuery}`),
    ]);
    state.incidentsFiltered = Array.isArray(incRes.data) ? incRes.data : [];
    state.incidentsSummary = incSumRes.data;
    state.sleepingFiltered = Array.isArray(sleepRes.data) ? sleepRes.data : [];
    state.sleepingSummary = sleepSumRes.data;

    if (shouldRenderAll) {
      renderTopAndExecution();
      renderClusterOverview();
      renderTables();
      renderActiveFilterChips();
      renderInspector();
    }
  } catch (err) {
    setLeftState("error", `Filter query failed: ${err.message}`);
  }
}

function populateFilterDropdowns() {
  const clusters = new Set();
  const vendors = new Set();
  const sites = new Set();

  for (const inc of state.incidentsAll) {
    if (inc.cluster) clusters.add(inc.cluster);
    if (inc.vendor) vendors.add(inc.vendor);
    if (inc.siteId) sites.add(inc.siteId);
  }
  for (const sc of state.sleepingAll) {
    if (sc.cluster) clusters.add(sc.cluster);
    if (sc.vendor) vendors.add(sc.vendor);
    if (sc.siteId) sites.add(sc.siteId);
  }
  for (const vs of state.analyticsSummary?.vendorPrbStats || []) {
    if (vs.vendor) vendors.add(vs.vendor);
  }

  fillSelectOptions(el["filter-cluster"], "All Clusters", [...clusters].sort(), state.filters.cluster);
  fillSelectOptions(el["filter-vendor"], "All Vendors", [...vendors].sort(), state.filters.vendor);
}

function fillSelectOptions(selectEl, allLabel, values, currentValue) {
  const prev = currentValue || "";
  selectEl.innerHTML = `<option value="">${escapeHtml(allLabel)}</option>`;
  for (const val of values) {
    const opt = document.createElement("option");
    opt.value = val;
    opt.textContent = val;
    if (val === prev) opt.selected = true;
    selectEl.appendChild(opt);
  }
  if (prev && !values.includes(prev)) {
    selectEl.value = "";
  }
}

function clearAllFilters() {
  state.filters = {
    search: "",
    cluster: "",
    vendor: "",
    site: "",
    classification: "",
  };
  el["search-input"].value = "";
  el["filter-cluster"].value = "";
  el["filter-vendor"].value = "";
  el["filter-site"].value = "";
  el["filter-classification"].value = "";
  refreshFilteredTables();
}

function renderAll() {
  renderTopAndExecution();
  renderClusterOverview();
  renderNetworkHealthChart();
  renderKpiBento();
  renderAnalyticsCharts();
  renderActiveFilterChips();
  renderTables();
  renderInspector();
  renderHandoverSummary();
}

/* =========================================================================
   1. TOP NAVIGATION & PIPELINE EXECUTION SUMMARY
   ========================================================================= */
function renderTopAndExecution() {
  const health = state.health;
  const pipe = state.pipelineStatus;
  const cleanReadings = state.analyticsSummary?.cleanReadings ?? 0;

  if (health) {
    const dbOk = String(health.databaseStatus || "").toUpperCase() === "CONNECTED";
    setChip(el["health-chip"], el["health-chip-text"], dbOk ? "ok" : "warn", `DB: ${health.databaseStatus || "OK"}`);
    if (el["health-db-tag"]) {
      el["health-db-tag"].textContent = `H2 ${health.databaseStatus || "UNKNOWN"}`;
    }
  } else {
    setChip(el["health-chip"], el["health-chip-text"], "muted", "DB: Checking");
  }

  const pipeState = String(pipe?.state || "IDLE").toUpperCase();
  let chipVariant = "muted";
  let chipText = `Pipeline: ${pipeState}`;
  if (pipeState === "COMPLETED") {
    chipVariant = "ok";
    chipText = `Pipeline: COMPLETED (${pipe.workers}w)`;
  } else if (pipeState === "RUNNING") {
    chipVariant = "warn";
    chipText = `Pipeline: RUNNING (${pipe.workers}w)`;
  } else if (pipeState === "FAILED") {
    chipVariant = "danger";
    chipText = "Pipeline: FAILED";
  } else if (cleanReadings > 0) {
    chipVariant = "ok";
    chipText = `DB Seeded (${cleanReadings.toLocaleString()} rows)`;
  }
  setChip(el["pipeline-chip"], el["pipeline-chip-text"], chipVariant, chipText);

  const lastTs = pipe?.completedAt || pipe?.startedAt || null;
  el["last-analysis-ts"].textContent = lastTs
    ? formatUtcTimestamp(lastTs)
    : cleanReadings > 0
      ? "Loaded from H2 state"
      : "Not yet executed";

  el["exec-state"].textContent =
    pipeState === "IDLE" && cleanReadings > 0 ? "READY (H2)" : pipeState;
  el["exec-raw"].textContent = pipe?.rawRows ? pipe.rawRows.toLocaleString() : cleanReadings ? cleanReadings.toLocaleString() : "--";
  el["exec-clean"].textContent = (pipe?.cleanReadings || cleanReadings)
    ? (pipe?.cleanReadings || cleanReadings).toLocaleString()
    : "--";
  el["exec-duration"].textContent = pipe?.durationMs ? `${pipe.durationMs.toLocaleString()} ms` : "--";
  el["exec-throughput"].textContent = pipe?.rowsPerSecond
    ? `${Math.round(pipe.rowsPerSecond).toLocaleString()} rows/s`
    : "--";
}

function setChip(chipEl, textEl, variant, text) {
  chipEl.className = `status-chip ${variant}`;
  textEl.textContent = text;
}

/* =========================================================================
   2. NETWORK HEALTH OVERVIEW (CLUSTER GRID + DOUGHNUT)
   ========================================================================= */
function buildClusterAggregation() {
  const map = new Map();
  const ensure = (name) => {
    if (!map.has(name)) {
      map.set(name, {
        cluster: name,
        siteIncidents: 0,
        unplannedIncidents: 0,
        plannedIncidents: 0,
        cellIncidents: 0,
        sleepingSuspects: 0,
        affectedCells: new Set(),
        vendors: new Set(),
      });
    }
    return map.get(name);
  };

  for (const inc of state.incidentsAll) {
    const name = inc.cluster || "UNASSIGNED";
    const entry = ensure(name);
    entry.siteIncidents += 1;
    if (inc.classification === "UNPLANNED") entry.unplannedIncidents += 1;
    else entry.plannedIncidents += 1;
    if (inc.vendor) entry.vendors.add(inc.vendor);
    for (const cid of inc.affectedCellIds || []) {
      entry.affectedCells.add(cid);
    }
    entry.cellIncidents += Array.isArray(inc.cellIncidents)
      ? inc.cellIncidents.length
      : (inc.affectedCellIds || []).length;
  }

  for (const sc of state.sleepingAll) {
    const name = sc.cluster || "UNASSIGNED";
    const entry = ensure(name);
    entry.sleepingSuspects += 1;
    if (sc.cellId) entry.affectedCells.add(sc.cellId);
    if (sc.vendor) entry.vendors.add(sc.vendor);
  }

  return [...map.values()].sort((a, b) => {
    const scoreA = a.unplannedIncidents * 4 + a.sleepingSuspects * 3 + a.plannedIncidents;
    const scoreB = b.unplannedIncidents * 4 + b.sleepingSuspects * 3 + b.plannedIncidents;
    return scoreB - scoreA || a.cluster.localeCompare(b.cluster);
  });
}

function renderClusterOverview() {
  const clusters = buildClusterAggregation();
  const container = el["cluster-overview-grid"];
  if (!clusters.length) {
    container.innerHTML = `<div class="empty-inline-box">No cluster incident or sleeping-cell telemetry loaded yet. Click <strong>Run Analysis</strong> to populate the cluster health grid.</div>`;
    return;
  }

  container.innerHTML = clusters
    .map((c) => {
      let sev = "ok";
      let sevLabel = "NOMINAL";
      if (c.unplannedIncidents > 0 || c.sleepingSuspects > 0) {
        sev = c.unplannedIncidents >= 2 || (c.unplannedIncidents >= 1 && c.sleepingSuspects >= 1) ? "danger" : "warn";
        sevLabel = sev === "danger" ? "CRITICAL" : "DEGRADED";
      } else if (c.plannedIncidents > 0) {
        sev = "warn";
        sevLabel = "MAINT";
      }
      const activeClass = state.filters.cluster === c.cluster ? " active-cluster" : "";
      return `
        <button type="button" class="cluster-tile${activeClass}" data-cluster="${escapeHtml(c.cluster)}" data-severity="${sev}">
          <div class="cluster-tile-top">
            <span class="cluster-name">${escapeHtml(c.cluster)}</span>
            <span class="cluster-sev-tag sev-${sev}">${sevLabel}</span>
          </div>
          <div class="cluster-stats-line">
            <span>Unpl <strong>${c.unplannedIncidents}</strong></span>
            <span>Slp <strong>${c.sleepingSuspects}</strong></span>
            <span>Plan <strong>${c.plannedIncidents}</strong></span>
            <span>Cells <strong>${c.affectedCells.size}</strong></span>
          </div>
        </button>
      `;
    })
    .join("");

  container.querySelectorAll(".cluster-tile").forEach((btn) => {
    btn.addEventListener("click", () => {
      const targetCluster = btn.dataset.cluster;
      state.filters.cluster = state.filters.cluster === targetCluster ? "" : targetCluster;
      el["filter-cluster"].value = state.filters.cluster;
      refreshFilteredTables();
    });
  });
}

function renderNetworkHealthChart() {
  const ctx = el["network-health-chart"]?.getContext("2d");
  if (!ctx || typeof Chart === "undefined") return;

  destroyChart("networkHealth");

  const affectedIncidentCells = new Set();
  for (const inc of state.incidentsAll) {
    for (const cid of inc.affectedCellIds || []) affectedIncidentCells.add(cid);
  }
  const sleepingCells = new Set(state.sleepingAll.map((s) => s.cellId));
  const combinedAffected = new Set([...affectedIncidentCells, ...sleepingCells]);

  const totalCells = state.cellsAnalyzed;
  const incidentOnlyCount = [...affectedIncidentCells].filter((id) => !sleepingCells.has(id)).length;
  const sleepingCount = sleepingCells.size;
  const healthyCount = totalCells && totalCells >= combinedAffected.size ? totalCells - combinedAffected.size : null;

  const labels = [];
  const data = [];
  const colors = [];

  if (healthyCount !== null) {
    labels.push("Healthy / Nominal");
    data.push(healthyCount);
    colors.push(PALETTE.cyan);
  }
  labels.push("Incident-Impacted");
  data.push(incidentOnlyCount);
  colors.push(PALETTE.amber);

  labels.push("Sleeping Suspects");
  data.push(sleepingCount);
  colors.push(PALETTE.red);

  if (data.every((v) => v === 0)) {
    labels.splice(0, labels.length, "Awaiting Telemetry");
    data.splice(0, data.length, 1);
    colors.splice(0, colors.length, PALETTE.slate);
  }

  el["health-viz-sub"].textContent =
    totalCells !== null
      ? `${healthyCount ?? 0} nominal vs ${combinedAffected.size} impacted across ${totalCells} cells`
      : `${combinedAffected.size} impacted cells (${incidentOnlyCount} outage, ${sleepingCount} sleeping)`;

  state.charts.networkHealth = new Chart(ctx, {
    type: "doughnut",
    data: {
      labels,
      datasets: [
        {
          data,
          backgroundColor: colors,
          borderColor: "#0f172a",
          borderWidth: 2,
          hoverOffset: 4,
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      cutout: "66%",
      plugins: {
        legend: {
          position: "bottom",
          labels: { padding: 10, font: { size: 10 } },
        },
      },
    },
  });
}

/* =========================================================================
   3. KPI BENTO GRID + REAL-DATA SVG SPARKLINES
   ========================================================================= */
function renderKpiBento() {
  const analytics = state.analyticsSummary;
  const pipe = state.pipelineStatus;
  const cleanReadings = analytics?.cleanReadings ?? 0;

  const affectedCells = new Set();
  let plannedCount = 0;
  let unplannedCount = 0;
  for (const inc of state.incidentsAll) {
    for (const cid of inc.affectedCellIds || []) affectedCells.add(cid);
    if (inc.classification === "UNPLANNED") unplannedCount += 1;
    else plannedCount += 1;
  }
  for (const sc of state.sleepingAll) {
    if (sc.cellId) affectedCells.add(sc.cellId);
  }

  const vendorStats = analytics?.vendorPrbStats || [];
  const vendorNonNull = vendorStats.map((v) => v.nonNullCount || 0);
  const vendorMeans = vendorStats.map((v) =>
    v.normalizedMean !== null && v.normalizedMean !== undefined ? Number(v.normalizedMean) : 0
  );

  // 1. Cells
  if (state.cellsAnalyzed !== null) {
    el["kpi-total-cells"].textContent = state.cellsAnalyzed.toLocaleString();
    el["kpi-cells-pill"].textContent = `${affectedCells.size} impacted`;
    el["kpi-cells-pill"].className = `kpi-pill ${affectedCells.size > 0 ? "pill-amber" : "pill-cyan"}`;
    el["kpi-total-cells-sub"].textContent = `${state.cellsAnalyzed - affectedCells.size} nominal cells`;
  } else {
    el["kpi-total-cells"].textContent = affectedCells.size ? `${affectedCells.size}*` : "--";
    el["kpi-cells-pill"].textContent = affectedCells.size ? "Impacted only" : "Idle";
    el["kpi-cells-pill"].className = `kpi-pill ${affectedCells.size ? "pill-amber" : "pill-cyan"}`;
    el["kpi-total-cells-sub"].textContent = "Run Analysis for full cell count";
  }
  const clusterCellCounts = buildClusterAggregation().map((c) => c.affectedCells.size);
  renderSparkBars(el["spark-cells"], clusterCellCounts.length ? clusterCellCounts : [0], PALETTE.cyan);

  // 2. KPI Readings
  el["kpi-readings"].textContent = cleanReadings ? cleanReadings.toLocaleString() : "--";
  const lateSuffix = state.lateResult
    ? `+${state.lateResult.insertedCount || 0} ins / ${state.lateResult.replacedCount || 0} repl`
    : "Deduplicated R1";
  el["kpi-readings-pill"].textContent = cleanReadings ? "Canonical" : "Empty";
  el["kpi-readings-pill"].className = `kpi-pill ${cleanReadings ? "pill-teal" : "pill-amber"}`;
  el["kpi-readings-sub"].textContent = lateSuffix;
  renderSparkBars(el["spark-readings"], vendorNonNull.length ? vendorNonNull : [0], PALETTE.teal);

  // 3. Site Incidents
  const totalSiteInc = state.incidentsAll.length;
  const totalCellInc = state.incidentsAll.reduce((acc, inc) => acc + (inc.cellIncidents?.length || 0), 0);
  el["kpi-incidents"].textContent = totalSiteInc.toLocaleString();
  el["kpi-incidents-pill"].textContent = `${totalCellInc} cell-level`;
  el["kpi-incidents-pill"].className = `kpi-pill ${totalSiteInc > 0 ? "pill-amber" : "pill-cyan"}`;
  el["kpi-incidents-sub"].textContent = `${plannedCount} planned / ${unplannedCount} unplanned`;
  renderSparkBars(
    el["spark-incidents"],
    buildClusterAggregation().map((c) => c.siteIncidents),
    PALETTE.amber
  );

  // 4. Unplanned Incidents
  el["kpi-unplanned"].textContent = unplannedCount.toLocaleString();
  const unplannedRatio = totalSiteInc > 0 ? Math.round((unplannedCount / totalSiteInc) * 100) : 0;
  el["kpi-unplanned-pill"].textContent = totalSiteInc > 0 ? `${unplannedRatio}% of total` : "0%";
  el["kpi-unplanned-pill"].className = `kpi-pill ${unplannedCount > 0 ? "pill-red" : "pill-cyan"}`;
  el["kpi-unplanned-sub"].textContent = unplannedCount > 0 ? "Outside maintenance windows" : "No unplanned outages";
  renderSparkBars(
    el["spark-unplanned"],
    buildClusterAggregation().map((c) => c.unplannedIncidents),
    PALETTE.red
  );

  // 5. Sleeping Suspects
  const highConf = state.sleepingAll.filter((s) => s.confidence === "HIGH").length;
  el["kpi-sleeping"].textContent = state.sleepingAll.length.toLocaleString();
  el["kpi-sleeping-pill"].textContent = `${highConf} HIGH conf`;
  el["kpi-sleeping-pill"].className = `kpi-pill ${state.sleepingAll.length > 0 ? "pill-red" : "pill-cyan"}`;
  el["kpi-sleeping-sub"].textContent = `${state.sleepingAll.length - highConf} MEDIUM / Day 2 zero-delta`;
  renderSparkBars(
    el["spark-sleeping"],
    state.sleepingAll.map((s) => Math.abs(Number(s.trafficChangePercent) || 0)),
    PALETTE.red
  );

  // 6. Mean PRB
  const meanPrb = analytics?.meanPrbPercent;
  el["kpi-prb"].textContent = meanPrb !== null && meanPrb !== undefined ? `${Number(meanPrb).toFixed(2)}%` : "--";
  const highPrbVendor = vendorStats.reduce(
    (best, cur) => ((cur.normalizedMean || 0) > (best?.normalizedMean || 0) ? cur : best),
    null
  );
  el["kpi-prb-pill"].textContent = highPrbVendor
    ? `Peak: ${highPrbVendor.vendor}`
    : "Normalized";
  el["kpi-prb-pill"].className = `kpi-pill ${meanPrb > 75 ? "pill-amber" : "pill-cyan"}`;
  el["kpi-prb-sub"].textContent = "CHARLIE scaled x100; NULLs excluded";
  renderSparkLine(el["spark-prb"], vendorMeans.length ? vendorMeans : [0], PALETTE.cyan);

  // 7. Total Traffic
  const totalGb = analytics?.totalTrafficGb;
  el["kpi-traffic"].textContent =
    totalGb !== null && totalGb !== undefined
      ? `${Number(totalGb).toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 })} GB`
      : "--";
  const day1SuspectGb = state.sleepingAll.reduce((acc, s) => acc + (Number(s.day1TrafficGb) || 0), 0);
  const day2SuspectGb = state.sleepingAll.reduce((acc, s) => acc + (Number(s.day2TrafficGb) || 0), 0);
  el["kpi-traffic-pill"].textContent = "Decimal GB";
  el["kpi-traffic-pill"].className = "kpi-pill pill-teal";
  el["kpi-traffic-sub"].textContent = state.sleepingAll.length
    ? `Suspects D1 ${day1SuspectGb.toFixed(1)} -> D2 ${day2SuspectGb.toFixed(1)} GB`
    : "R3 counter-delta sum";
  renderSparkBars(
    el["spark-traffic"],
    state.sleepingAll.length ? state.sleepingAll.map((s) => Number(s.day1TrafficGb) || 0) : [0],
    PALETTE.teal
  );

  // 8. Pipeline Performance
  if (pipe?.rowsPerSecond) {
    el["kpi-throughput"].textContent = `${Math.round(pipe.rowsPerSecond).toLocaleString()} r/s`;
    el["kpi-perf-pill"].textContent = `${pipe.workers} worker(s)`;
    el["kpi-perf-pill"].className = "kpi-pill pill-teal";
    el["kpi-throughput-sub"].textContent = `${pipe.rawRows.toLocaleString()} rows in ${pipe.durationMs} ms`;
    renderSparkBars(el["spark-throughput"], [pipe.rawRows, pipe.cleanReadings, Math.round(pipe.rowsPerSecond)], PALETTE.indigo);
  } else {
    el["kpi-throughput"].textContent = "--";
    el["kpi-perf-pill"].textContent = "Not benchmarked";
    el["kpi-perf-pill"].className = "kpi-pill pill-cyan";
    el["kpi-throughput-sub"].textContent = "Click Run Analysis to measure throughput";
    renderSparkBars(el["spark-throughput"], [0], PALETTE.slate);
  }
}

function renderSparkBars(svgEl, values, color) {
  if (!svgEl) return;
  const nums = (values && values.length ? values : [0]).map((v) => Math.max(0, Number(v) || 0));
  const max = Math.max(...nums, 1);
  const w = 120;
  const h = 28;
  const pad = 2;
  const count = nums.length;
  const slot = (w - pad * 2) / Math.max(count, 1);
  const barW = Math.max(3, Math.min(18, slot - 2));

  const rects = nums
    .map((val, idx) => {
      const barH = Math.max(val > 0 ? 3 : 2, (val / max) * (h - 4));
      const x = pad + idx * slot + (slot - barW) / 2;
      const y = h - barH;
      const opacity = val === 0 ? 0.25 : 0.72 + (idx / Math.max(count, 1)) * 0.28;
      return `<rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${barW.toFixed(1)}" height="${barH.toFixed(
        1
      )}" rx="1.5" fill="${color}" fill-opacity="${opacity.toFixed(2)}"/>`;
    })
    .join("");
  svgEl.innerHTML = `<svg viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" aria-hidden="true">${rects}</svg>`;
}

function renderSparkLine(svgEl, values, color) {
  if (!svgEl) return;
  const nums = (values && values.length >= 2 ? values : [values?.[0] || 0, values?.[0] || 0]).map(
    (v) => Number(v) || 0
  );
  const min = Math.min(...nums, 0);
  const max = Math.max(...nums, 1);
  const span = Math.max(max - min, 1);
  const w = 120;
  const h = 28;
  const pts = nums.map((val, idx) => {
    const x = (idx / Math.max(nums.length - 1, 1)) * (w - 8) + 4;
    const y = h - 4 - ((val - min) / span) * (h - 8);
    return [x, y];
  });
  const lineD = pts.map((p, i) => `${i === 0 ? "M" : "L"}${p[0].toFixed(1)},${p[1].toFixed(1)}`).join(" ");
  const areaD = `${lineD} L${pts[pts.length - 1][0].toFixed(1)},${h} L${pts[0][0].toFixed(1)},${h} Z`;
  const dots = pts
    .map((p) => `<circle cx="${p[0].toFixed(1)}" cy="${p[1].toFixed(1)}" r="2.2" fill="${color}"/>`)
    .join("");
  svgEl.innerHTML = `<svg viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" aria-hidden="true"><path d="${areaD}" fill="${color}" fill-opacity="0.16"/><path d="${lineD}" fill="none" stroke="${color}" stroke-width="1.8" stroke-linecap="round"/>${dots}</svg>`;
}

/* =========================================================================
   4. ANALYTICS CHARTS A, B, C, D, E, F (STRICTLY FROM REAL API DATA)
   ========================================================================= */
function destroyChart(key) {
  if (state.charts[key]) {
    state.charts[key].destroy();
    state.charts[key] = null;
  }
}

function toggleEmpty(emptyEl, isEmpty, message = "No data available.") {
  if (!emptyEl) return;
  if (isEmpty) {
    emptyEl.textContent = message;
    emptyEl.classList.remove("hidden");
  } else {
    emptyEl.classList.add("hidden");
  }
}

function renderAnalyticsCharts() {
  renderChartATrafficComparison();
  renderChartBPrbDistribution();
  renderChartCAvailabilityTimeline();
  renderChartDIncidentTimeline();
  renderChartEClusterComparison();
  renderChartFVendorPerformance();
}

// Chart A: Sleeping-cell Day 1 vs Day 2 Traffic Comparison (only real Day 1 vs Day 2 traffic breakdown exposed by API)
function renderChartATrafficComparison() {
  const canvas = el["traffic-trend-chart"];
  const emptyEl = el["traffic-chart-empty"];
  if (!canvas || typeof Chart === "undefined") return;

  destroyChart("trafficTrend");

  const suspects = state.sleepingAll;
  if (!suspects.length) {
    toggleEmpty(emptyEl, true, "No sleeping-cell Day 1 vs Day 2 traffic breakdown available yet. Run Analysis to populate.");
    return;
  }
  toggleEmpty(emptyEl, false);

  const labels = suspects.map((s) => `${s.cellId} (${s.vendor})`);
  const day1Data = suspects.map((s) => Number(s.day1TrafficGb) || 0);
  const day2Data = suspects.map((s) => Number(s.day2TrafficGb) || 0);

  state.charts.trafficTrend = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels,
      datasets: [
        {
          label: "Day 1 Baseline (GB)",
          data: day1Data,
          backgroundColor: PALETTE.cyan,
          borderRadius: 4,
        },
        {
          label: "Day 2 Observed (GB)",
          data: day2Data,
          backgroundColor: PALETTE.red,
          borderRadius: 4,
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      plugins: {
        tooltip: {
          callbacks: {
            afterBody: (items) => {
              const idx = items[0]?.dataIndex;
              const s = suspects[idx];
              if (!s) return "";
              return [
                `Change: ${Number(s.trafficChangePercent).toFixed(2)}%`,
                `Busy Zero Intervals: ${s.busyZeroIntervals}`,
              ];
            },
          },
        },
      },
      scales: {
        y: {
          beginAtZero: true,
          title: { display: true, text: "Traffic Volume (Decimal GB)", color: PALETTE.tick },
        },
      },
    },
  });
}

// Chart B: Vendor Normalized PRB Spread (Min, P50, Mean, P95, Max)
function renderChartBPrbDistribution() {
  const canvas = el["prb-dist-chart"];
  const emptyEl = el["prb-chart-empty"];
  if (!canvas || typeof Chart === "undefined") return;

  destroyChart("prbDist");

  const stats = state.analyticsSummary?.vendorPrbStats || [];
  if (!stats.length) {
    toggleEmpty(emptyEl, true, "No vendor PRB statistics returned yet. Run Analysis to compute PRB spread.");
    return;
  }
  toggleEmpty(emptyEl, false);

  const scaleToPct = (rawVal, scale) => {
    if (rawVal === null || rawVal === undefined) return 0;
    return scale === "0..1" ? Number(rawVal) * 100 : Number(rawVal);
  };

  const labels = stats.map((v) => `${v.vendor} (${v.scale})`);
  state.charts.prbDist = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels,
      datasets: [
        {
          label: "Min %",
          data: stats.map((v) => round2(scaleToPct(v.rawMin, v.scale))),
          backgroundColor: PALETTE.slateSoft,
          borderColor: PALETTE.slate,
          borderWidth: 1,
          borderRadius: 3,
        },
        {
          label: "Median P50 %",
          data: stats.map((v) => round2(scaleToPct(v.rawP50, v.scale))),
          backgroundColor: PALETTE.teal,
          borderRadius: 3,
        },
        {
          label: "Mean %",
          data: stats.map((v) => round2(v.normalizedMean || 0)),
          backgroundColor: PALETTE.cyan,
          borderRadius: 3,
        },
        {
          label: "P95 %",
          data: stats.map((v) => round2(scaleToPct(v.rawP95, v.scale))),
          backgroundColor: PALETTE.amber,
          borderRadius: 3,
        },
        {
          label: "Max %",
          data: stats.map((v) => round2(scaleToPct(v.rawMax, v.scale))),
          backgroundColor: PALETTE.red,
          borderRadius: 3,
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      plugins: {
        tooltip: {
          callbacks: {
            afterBody: (items) => {
              const v = stats[items[0]?.dataIndex];
              if (!v) return "";
              return [
                `Non-NULL rows: ${Number(v.nonNullCount).toLocaleString()}`,
                `NULL rows excluded: ${Number(v.nullCount).toLocaleString()}`,
              ];
            },
          },
        },
      },
      scales: {
        y: {
          beginAtZero: true,
          max: 100,
          title: { display: true, text: "Normalized PRB Utilization (%)", color: PALETTE.tick },
        },
      },
    },
  });
}

// Chart C: 48-Hour Hourly Anomaly Timeline (Down Cell-Intervals vs Sleeping Zero-Traffic Intervals)
function renderChartCAvailabilityTimeline() {
  const canvas = el["availability-timeline-chart"];
  const emptyEl = el["avail-chart-empty"];
  if (!canvas || typeof Chart === "undefined") return;

  destroyChart("availabilityTimeline");

  const buckets = new Map();
  let minMs = Infinity;
  let maxMs = -Infinity;

  const trackMs = (ms) => {
    if (Number.isFinite(ms)) {
      if (ms < minMs) minMs = ms;
      if (ms > maxMs) maxMs = ms;
    }
  };

  for (const inc of state.incidentsAll) {
    for (const ci of inc.cellIncidents || []) {
      const s = Date.parse(ci.startTimestamp);
      const e = Date.parse(ci.endTimestamp);
      if (!Number.isFinite(s) || !Number.isFinite(e)) continue;
      trackMs(s);
      trackMs(e);
      for (let t = s; t < e; t += 5 * 60 * 1000) {
        const hourKey = Math.floor(t / 3600000) * 3600000;
        if (!buckets.has(hourKey)) buckets.set(hourKey, { outageIntervals: 0, sleepingZeroIntervals: 0 });
        buckets.get(hourKey).outageIntervals += 1;
      }
    }
  }

  for (const sc of state.sleepingAll) {
    for (const st of sc.streaks || []) {
      const s = Date.parse(st.startTimestamp);
      const e = Date.parse(st.endTimestamp);
      if (!Number.isFinite(s) || !Number.isFinite(e)) continue;
      trackMs(s);
      trackMs(e);
      for (let t = s; t <= e; t += 5 * 60 * 1000) {
        const hourKey = Math.floor(t / 3600000) * 3600000;
        if (!buckets.has(hourKey)) buckets.set(hourKey, { outageIntervals: 0, sleepingZeroIntervals: 0 });
        buckets.get(hourKey).sleepingZeroIntervals += 1;
      }
    }
  }

  if (!buckets.size) {
    toggleEmpty(emptyEl, true, "No outage or sleeping-cell streak intervals recorded yet.");
    return;
  }
  toggleEmpty(emptyEl, false);

  const startHour = Math.floor(minMs / 3600000) * 3600000;
  const endHour = Math.floor(maxMs / 3600000) * 3600000;
  const hourKeys = [];
  for (let h = startHour; h <= endHour; h += 3600000) {
    hourKeys.push(h);
  }

  const labels = hourKeys.map((h) => formatShortHourUtc(h));
  const outageSeries = hourKeys.map((h) => buckets.get(h)?.outageIntervals || 0);
  const sleepingSeries = hourKeys.map((h) => buckets.get(h)?.sleepingZeroIntervals || 0);

  state.charts.availabilityTimeline = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels,
      datasets: [
        {
          label: "Cell Outage Intervals (avail_sec = 0)",
          data: outageSeries,
          backgroundColor: PALETTE.amber,
          borderRadius: 2,
          stack: "anomalies",
        },
        {
          label: "Sleeping Zero-Traffic Streak Intervals",
          data: sleepingSeries,
          backgroundColor: PALETTE.red,
          borderRadius: 2,
          stack: "anomalies",
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      scales: {
        x: {
          stacked: true,
          ticks: { maxRotation: 0, autoSkip: true, maxTicksLimit: 12 },
        },
        y: {
          stacked: true,
          beginAtZero: true,
          title: { display: true, text: "5-Min Cell-Intervals / Hour", color: PALETTE.tick },
        },
      },
    },
  });
}

// Chart D: Interactive 48-Hour Incident Timeline (click any bar to inspect incident)
function renderChartDIncidentTimeline() {
  const canvas = el["incident-timeline-chart"];
  const emptyEl = el["incident-timeline-empty"];
  if (!canvas || typeof Chart === "undefined") return;

  destroyChart("incidentTimeline");

  const incidents = [...state.incidentsAll].sort(
    (a, b) => Date.parse(a.startTimestamp) - Date.parse(b.startTimestamp)
  );
  if (!incidents.length) {
    toggleEmpty(emptyEl, true, "No site-level incidents detected yet. Run Analysis to populate the timeline.");
    return;
  }
  toggleEmpty(emptyEl, false);

  const times = incidents.flatMap((inc) => [Date.parse(inc.startTimestamp), Date.parse(inc.endTimestamp)]);
  const minTime = Math.min(...times);
  const maxTime = Math.max(...times);

  const labels = incidents.map((inc) => `${inc.incidentId} (${inc.siteId})`);
  const plannedData = incidents.map((inc) =>
    inc.classification === "PLANNED"
      ? [Date.parse(inc.startTimestamp), Date.parse(inc.endTimestamp)]
      : null
  );
  const unplannedData = incidents.map((inc) =>
    inc.classification === "UNPLANNED"
      ? [Date.parse(inc.startTimestamp), Date.parse(inc.endTimestamp)]
      : null
  );

  state.charts.incidentTimeline = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels,
      datasets: [
        {
          label: "UNPLANNED Outage Window",
          data: unplannedData,
          backgroundColor: incidents.map((inc) =>
            inc.incidentId === state.selectedIncidentId ? "#fb7185" : PALETTE.red
          ),
          borderColor: incidents.map((inc) =>
            inc.incidentId === state.selectedIncidentId ? "#ffffff" : "transparent"
          ),
          borderWidth: 1.5,
          borderRadius: 4,
          borderSkipped: false,
          barThickness: 12,
        },
        {
          label: "PLANNED Maintenance Window",
          data: plannedData,
          backgroundColor: incidents.map((inc) =>
            inc.incidentId === state.selectedIncidentId ? "#67e8f9" : PALETTE.cyan
          ),
          borderColor: incidents.map((inc) =>
            inc.incidentId === state.selectedIncidentId ? "#ffffff" : "transparent"
          ),
          borderWidth: 1.5,
          borderRadius: 4,
          borderSkipped: false,
          barThickness: 12,
        },
      ],
    },
    options: {
      indexAxis: "y",
      responsive: true,
      maintainAspectRatio: false,
      onClick: (_event, elements) => {
        if (!elements || !elements.length) return;
        const idx = elements[0].index;
        const target = incidents[idx];
        if (target) {
          setTimeout(() => selectIncidentFromTimeline(target.incidentId), 0);
        }
      },
      onHover: (event, elements) => {
        if (event?.native?.target) {
          event.native.target.style.cursor = elements.length ? "pointer" : "default";
        }
      },
      plugins: {
        tooltip: {
          callbacks: {
            label: (ctx) => {
              const inc = incidents[ctx.dataIndex];
              if (!inc) return "";
              return [
                `${inc.classification} • ${inc.cluster} • ${inc.vendor}`,
                `Window: ${formatUtcTimestamp(inc.startTimestamp)} -> ${formatUtcTimestamp(inc.endTimestamp)}`,
                `Duration: ${inc.durationMinutes} min • Cells: ${(inc.affectedCellIds || []).join(", ")}`,
                "Click bar to open in Inspector",
              ];
            },
          },
        },
      },
      scales: {
        x: {
          type: "linear",
          min: minTime - 30 * 60 * 1000,
          max: maxTime + 30 * 60 * 1000,
          ticks: {
            maxTicksLimit: 9,
            callback: (val) => formatShortHourUtc(Number(val)),
          },
          title: { display: true, text: "Incident Interval (UTC Timeline)", color: PALETTE.tick },
        },
        y: {
          ticks: { font: { size: 10 } },
        },
      },
    },
  });
  state.charts.incidentTimeline.$nocIncidents = incidents;
}

function updateIncidentTimelineHighlight() {
  const chart = state.charts.incidentTimeline;
  if (!chart || !chart.$nocIncidents) return;
  const incidents = chart.$nocIncidents;
  const [unplannedDs, plannedDs] = chart.data.datasets;
  if (unplannedDs) {
    unplannedDs.backgroundColor = incidents.map((inc) =>
      inc.incidentId === state.selectedIncidentId ? "#fb7185" : PALETTE.red
    );
    unplannedDs.borderColor = incidents.map((inc) =>
      inc.incidentId === state.selectedIncidentId ? "#ffffff" : "transparent"
    );
  }
  if (plannedDs) {
    plannedDs.backgroundColor = incidents.map((inc) =>
      inc.incidentId === state.selectedIncidentId ? "#67e8f9" : PALETTE.cyan
    );
    plannedDs.borderColor = incidents.map((inc) =>
      inc.incidentId === state.selectedIncidentId ? "#ffffff" : "transparent"
    );
  }
  chart.update("none");
}

function selectIncidentFromTimeline(incidentId) {
  state.activeTab = "incidents";
  updateTabButtons();
  state.selectedIncidentId = incidentId;

  const isVisible = state.incidentsFiltered.some((inc) => inc.incidentId === incidentId);
  if (!isVisible) {
    clearAllFilters();
    state.selectedIncidentId = incidentId;
  } else {
    renderTables();
    renderInspector();
    updateIncidentTimelineHighlight();
  }

  el["inspector-content"]?.scrollIntoView({ behavior: "smooth", block: "nearest" });
}

// Chart E: Cluster Health Comparison
function renderChartEClusterComparison() {
  const canvas = el["cluster-comparison-chart"];
  const emptyEl = el["cluster-chart-empty"];
  if (!canvas || typeof Chart === "undefined") return;

  destroyChart("clusterComparison");

  const clusters = buildClusterAggregation();
  if (!clusters.length) {
    toggleEmpty(emptyEl, true, "No cluster comparison data available.");
    return;
  }
  toggleEmpty(emptyEl, false);

  state.charts.clusterComparison = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels: clusters.map((c) => c.cluster),
      datasets: [
        {
          label: "Affected Cells",
          data: clusters.map((c) => c.affectedCells.size),
          backgroundColor: PALETTE.indigo,
          borderRadius: 3,
        },
        {
          label: "Unplanned Incidents",
          data: clusters.map((c) => c.unplannedIncidents),
          backgroundColor: PALETTE.red,
          borderRadius: 3,
        },
        {
          label: "Planned Incidents",
          data: clusters.map((c) => c.plannedIncidents),
          backgroundColor: PALETTE.cyan,
          borderRadius: 3,
        },
        {
          label: "Sleeping Suspects",
          data: clusters.map((c) => c.sleepingSuspects),
          backgroundColor: PALETTE.amber,
          borderRadius: 3,
        },
      ],
    },
    options: {
      indexAxis: "y",
      responsive: true,
      maintainAspectRatio: false,
      scales: {
        x: {
          beginAtZero: true,
          ticks: { stepSize: 1 },
          title: { display: true, text: "Count", color: PALETTE.tick },
        },
      },
    },
  });
}

// Chart F: Vendor Performance Comparison + Vendor Stats Table
function renderChartFVendorPerformance() {
  const canvas = el["vendor-comparison-chart"];
  const emptyEl = el["vendor-chart-empty"];
  if (!canvas || typeof Chart === "undefined") return;

  destroyChart("vendorComparison");

  const prbStats = state.analyticsSummary?.vendorPrbStats || [];
  const vendors = [...new Set([
    ...prbStats.map((v) => v.vendor),
    ...state.incidentsAll.map((i) => i.vendor),
    ...state.sleepingAll.map((s) => s.vendor),
  ].filter(Boolean))].sort();

  if (!vendors.length) {
    toggleEmpty(emptyEl, true, "No vendor statistics loaded yet.");
    el["vendor-stats-table-wrap"].innerHTML = "";
    return;
  }
  toggleEmpty(emptyEl, false);

  const byVendor = new Map(vendors.map((v) => [
    v,
    {
      vendor: v,
      prb: prbStats.find((p) => p.vendor === v) || null,
      siteIncidents: 0,
      unplannedIncidents: 0,
      affectedCells: new Set(),
      sleepingSuspects: 0,
    },
  ]));

  for (const inc of state.incidentsAll) {
    const entry = byVendor.get(inc.vendor);
    if (!entry) continue;
    entry.siteIncidents += 1;
    if (inc.classification === "UNPLANNED") entry.unplannedIncidents += 1;
    for (const cid of inc.affectedCellIds || []) entry.affectedCells.add(cid);
  }
  for (const sc of state.sleepingAll) {
    const entry = byVendor.get(sc.vendor);
    if (!entry) continue;
    entry.sleepingSuspects += 1;
    if (sc.cellId) entry.affectedCells.add(sc.cellId);
  }

  const rows = [...byVendor.values()];

  state.charts.vendorComparison = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels: rows.map((r) => r.vendor),
      datasets: [
        {
          label: "Mean PRB (%)",
          data: rows.map((r) => round2(r.prb?.normalizedMean || 0)),
          backgroundColor: PALETTE.cyan,
          borderRadius: 4,
          yAxisID: "yPrb",
        },
        {
          label: "Affected Cells",
          data: rows.map((r) => r.affectedCells.size),
          backgroundColor: PALETTE.indigo,
          borderRadius: 4,
          yAxisID: "yCounts",
        },
        {
          label: "Site Incidents",
          data: rows.map((r) => r.siteIncidents),
          backgroundColor: PALETTE.amber,
          borderRadius: 4,
          yAxisID: "yCounts",
        },
        {
          label: "Sleeping Suspects",
          data: rows.map((r) => r.sleepingSuspects),
          backgroundColor: PALETTE.red,
          borderRadius: 4,
          yAxisID: "yCounts",
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      scales: {
        yPrb: {
          type: "linear",
          position: "left",
          beginAtZero: true,
          max: 100,
          title: { display: true, text: "Mean PRB (%)", color: PALETTE.cyan },
        },
        yCounts: {
          type: "linear",
          position: "right",
          beginAtZero: true,
          grid: { drawOnChartArea: false },
          title: { display: true, text: "Incidents / Cells", color: PALETTE.tick },
        },
      },
    },
  });

  el["vendor-stats-table-wrap"].innerHTML = `
    <div class="mini-table-wrap">
      <table class="data-table">
        <thead>
          <tr>
            <th>Vendor</th>
            <th>PRB Scale</th>
            <th>Mean PRB</th>
            <th>P95 (raw)</th>
            <th>Site Inc.</th>
            <th>Sleeping</th>
            <th>Non-NULL Rows</th>
          </tr>
        </thead>
        <tbody>
          ${rows
            .map((r) => {
              const p = r.prb;
              return `
                <tr>
                  <td><strong>${escapeHtml(r.vendor)}</strong></td>
                  <td class="mono">${escapeHtml(p?.scale || "--")}</td>
                  <td class="mono">${p?.normalizedMean != null ? `${Number(p.normalizedMean).toFixed(2)}%` : "--"}</td>
                  <td class="mono">${p?.rawP95 != null ? Number(p.rawP95).toFixed(3) : "--"}</td>
                  <td class="mono">${r.siteIncidents} (${r.unplannedIncidents} unpl.)</td>
                  <td class="mono">${r.sleepingSuspects}</td>
                  <td class="mono">${p?.nonNullCount != null ? Number(p.nonNullCount).toLocaleString() : "--"}</td>
                </tr>
              `;
            })
            .join("")}
        </tbody>
      </table>
    </div>
  `;
}

/* =========================================================================
   5. SPLIT-SCREEN INVESTIGATION WORKBENCH & INSPECTOR
   ========================================================================= */
function switchTab(tab) {
  state.activeTab = tab;
  updateTabButtons();
  renderActiveFilterChips();
  renderTables();
  renderInspector();
}

function updateTabButtons() {
  const isInc = state.activeTab === "incidents";
  el["tab-incidents"].classList.toggle("active", isInc);
  el["tab-sleeping"].classList.toggle("active", !isInc);
  el["tab-incidents"].setAttribute("aria-selected", String(isInc));
  el["tab-sleeping"].setAttribute("aria-selected", String(!isInc));
  el["filter-classification"].disabled = !isInc;
}

function computeIncidentSeverity(inc) {
  if (inc.classification === "PLANNED") return "PLANNED";
  const cellCount = (inc.affectedCellIds || []).length;
  if (inc.durationMinutes >= 60 || cellCount >= 2) return "CRITICAL";
  return "HIGH";
}

function getSearchFilteredIncidents() {
  const q = state.filters.search.toLowerCase();
  if (!q) return state.incidentsFiltered;
  return state.incidentsFiltered.filter((inc) => {
    const haystack = [
      inc.incidentId,
      inc.siteId,
      inc.cluster,
      inc.vendor,
      inc.classification,
      inc.maintenanceTicket,
      ...(inc.affectedCellIds || []),
    ]
      .filter(Boolean)
      .join(" ")
      .toLowerCase();
    return haystack.includes(q);
  });
}

function getSearchFilteredSleeping() {
  const q = state.filters.search.toLowerCase();
  if (!q) return state.sleepingFiltered;
  return state.sleepingFiltered.filter((sc) => {
    const haystack = [sc.cellId, sc.siteId, sc.cluster, sc.vendor, sc.confidence, sc.detectionReason]
      .filter(Boolean)
      .join(" ")
      .toLowerCase();
    return haystack.includes(q);
  });
}

function applyLocalAndRenderTables() {
  renderActiveFilterChips();
  renderTables();
  renderInspector();
}

function renderActiveFilterChips() {
  const bar = el["active-filters-bar"];
  const chips = [];
  if (state.filters.cluster) chips.push({ key: "cluster", label: `Cluster: ${state.filters.cluster}` });
  if (state.filters.vendor) chips.push({ key: "vendor", label: `Vendor: ${state.filters.vendor}` });
  if (state.filters.site) chips.push({ key: "site", label: `Site: ${state.filters.site}` });
  if (state.filters.classification) chips.push({ key: "classification", label: `Class: ${state.filters.classification}` });
  if (state.filters.search) chips.push({ key: "search", label: `Search: "${state.filters.search}"` });

  if (!chips.length) {
    bar.innerHTML = `<span class="filter-none-label">No active filters (showing full dataset)</span>`;
    return;
  }

  bar.innerHTML = chips
    .map(
      (c) => `
      <span class="active-filter-chip">
        <span>${escapeHtml(c.label)}</span>
        <button type="button" data-filter-key="${escapeHtml(c.key)}" aria-label="Remove ${escapeHtml(c.label)}">&times;</button>
      </span>
    `
    )
    .join("");

  bar.querySelectorAll("button[data-filter-key]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const k = btn.dataset.filterKey;
      state.filters[k] = "";
      if (k === "search") {
        el["search-input"].value = "";
        applyLocalAndRenderTables();
      } else {
        const selectMap = {
          cluster: el["filter-cluster"],
          vendor: el["filter-vendor"],
          site: el["filter-site"],
          classification: el["filter-classification"],
        };
        if (selectMap[k]) selectMap[k].value = "";
        refreshFilteredTables();
      }
    });
  });
}

function setLeftState(mode, message = "") {
  const box = el["left-state-box"];
  const tableWrap = el["left-table-container"];
  if (!mode) {
    box.classList.add("hidden");
    box.className = "state-box hidden";
    tableWrap.classList.remove("hidden");
    return;
  }
  box.className = `state-box ${mode}`;
  box.textContent = message;
  box.classList.remove("hidden");
  tableWrap.classList.add("hidden");
}

function renderTables() {
  const incRows = getSearchFilteredIncidents();
  const sleepRows = getSearchFilteredSleeping();

  el["tab-incidents-count"].textContent = String(incRows.length);
  el["tab-sleeping-count"].textContent = String(sleepRows.length);

  if (state.activeTab === "incidents") {
    el["incidents-table"].classList.remove("hidden");
    el["sleeping-table"].classList.add("hidden");

    if (!incRows.length) {
      setLeftState(
        "empty",
        state.incidentsAll.length
          ? "No incidents match your active filters or search query."
          : "No site incidents loaded yet. Click Run Analysis."
      );
      el["incidents-tbody"].innerHTML = "";
      return;
    }

    if (!incRows.some((r) => r.incidentId === state.selectedIncidentId)) {
      state.selectedIncidentId = incRows[0].incidentId;
    }

    setLeftState(null);
    el["incidents-tbody"].innerHTML = incRows
      .map((inc) => {
        const sev = computeIncidentSeverity(inc);
        const sevClass = sev === "CRITICAL" ? "badge-red" : sev === "HIGH" ? "badge-amber" : "badge-cyan";
        const clsBadge = inc.classification === "UNPLANNED" ? "badge-red" : "badge-cyan";
        const selectedClass = inc.incidentId === state.selectedIncidentId ? " selected" : "";
        return `
          <tr class="${selectedClass}" data-id="${escapeHtml(inc.incidentId)}">
            <td class="mono strong">${escapeHtml(inc.incidentId)}</td>
            <td><span class="badge ${sevClass}">${sev}</span></td>
            <td class="mono">${escapeHtml(inc.siteId)}</td>
            <td>${escapeHtml(inc.cluster)}</td>
            <td>${escapeHtml(inc.vendor)}</td>
            <td class="mono compact-ts">${escapeHtml(formatShortWindow(inc.startTimestamp, inc.endTimestamp))}</td>
            <td class="mono">${inc.durationMinutes}m</td>
            <td class="mono">${(inc.affectedCellIds || []).length}</td>
            <td><span class="badge ${clsBadge}">${escapeHtml(inc.classification)}</span></td>
          </tr>
        `;
      })
      .join("");

    el["incidents-tbody"].querySelectorAll("tr").forEach((tr) => {
      tr.addEventListener("click", () => {
        state.selectedIncidentId = tr.dataset.id;
        renderTables();
        renderInspector();
        updateIncidentTimelineHighlight();
      });
    });
  } else {
    el["incidents-table"].classList.add("hidden");
    el["sleeping-table"].classList.remove("hidden");

    if (!sleepRows.length) {
      setLeftState(
        "empty",
        state.sleepingAll.length
          ? "No sleeping-cell suspects match your active filters or search query."
          : "No sleeping-cell suspects loaded yet. Click Run Analysis."
      );
      el["sleeping-tbody"].innerHTML = "";
      return;
    }

    if (!sleepRows.some((r) => r.cellId === state.selectedSleepingCellId)) {
      state.selectedSleepingCellId = sleepRows[0].cellId;
    }

    setLeftState(null);
    el["sleeping-tbody"].innerHTML = sleepRows
      .map((sc) => {
        const confClass = sc.confidence === "HIGH" ? "badge-red" : "badge-amber";
        const selectedClass = sc.cellId === state.selectedSleepingCellId ? " selected" : "";
        return `
          <tr class="${selectedClass}" data-id="${escapeHtml(sc.cellId)}">
            <td class="mono strong">${escapeHtml(sc.cellId)}</td>
            <td class="mono">${escapeHtml(sc.siteId)}</td>
            <td>${escapeHtml(sc.cluster)}</td>
            <td>${escapeHtml(sc.vendor)}</td>
            <td class="mono">${Number(sc.day1TrafficGb).toFixed(2)}</td>
            <td class="mono">${Number(sc.day2TrafficGb).toFixed(2)}</td>
            <td class="mono danger-text">${Number(sc.trafficChangePercent).toFixed(1)}%</td>
            <td class="mono">${sc.busyZeroIntervals}</td>
            <td><span class="badge ${confClass}">${escapeHtml(sc.confidence)}</span></td>
          </tr>
        `;
      })
      .join("");

    el["sleeping-tbody"].querySelectorAll("tr").forEach((tr) => {
      tr.addEventListener("click", () => {
        state.selectedSleepingCellId = tr.dataset.id;
        renderTables();
        renderInspector();
      });
    });
  }
}

function renderInspector() {
  destroyChart("inspectorMini");

  if (state.activeTab === "incidents") {
    const inc = getSearchFilteredIncidents().find((i) => i.incidentId === state.selectedIncidentId);
    if (!inc) {
      el["inspector-kicker"].textContent = "Incident Inspector";
      el["inspector-title"].textContent = "Select an incident row or timeline bar";
      el["inspector-badges"].innerHTML = "";
      el["inspector-empty"].classList.remove("hidden");
      el["inspector-content"].classList.add("hidden");
      el["inspector-content"].innerHTML = "";
      return;
    }

    const sev = computeIncidentSeverity(inc);
    const sevBadge = sev === "CRITICAL" ? "badge-red" : sev === "HIGH" ? "badge-amber" : "badge-cyan";
    const clsBadge = inc.classification === "UNPLANNED" ? "badge-red" : "badge-cyan";
    const totalDownIntervals = (inc.cellIncidents || []).reduce(
      (sum, c) => sum + (Number(c.downIntervalCount) || 0),
      0
    );

    el["inspector-kicker"].textContent = `Incident Inspector • ${inc.cluster} • ${inc.vendor}`;
    el["inspector-title"].textContent = `${inc.incidentId} — Site ${inc.siteId}`;
    el["inspector-badges"].innerHTML = `
      <span class="badge ${sevBadge}">${sev}</span>
      <span class="badge ${clsBadge}">${escapeHtml(inc.classification)}</span>
    `;
    el["inspector-empty"].classList.add("hidden");
    el["inspector-content"].classList.remove("hidden");

    el["inspector-content"].innerHTML = `
      <div class="detail-grid">
        <div class="detail-cell"><div class="detail-k">Site / Cluster</div><div class="detail-v mono">${escapeHtml(inc.siteId)} / ${escapeHtml(inc.cluster)}</div></div>
        <div class="detail-cell"><div class="detail-k">Vendor</div><div class="detail-v">${escapeHtml(inc.vendor)}</div></div>
        <div class="detail-cell"><div class="detail-k">Start (UTC)</div><div class="detail-v mono">${escapeHtml(formatUtcTimestamp(inc.startTimestamp))}</div></div>
        <div class="detail-cell"><div class="detail-k">End Exclusive (UTC)</div><div class="detail-v mono">${escapeHtml(formatUtcTimestamp(inc.endTimestamp))}</div></div>
        <div class="detail-cell"><div class="detail-k">Duration</div><div class="detail-v mono">${inc.durationMinutes} minutes</div></div>
        <div class="detail-cell"><div class="detail-k">Down Cell-Intervals</div><div class="detail-v mono">${totalDownIntervals} (across ${(inc.affectedCellIds || []).length} cells)</div></div>
        <div class="detail-cell"><div class="detail-k">Maintenance Ticket</div><div class="detail-v mono">${escapeHtml(inc.maintenanceTicket || "None matching site/window")}</div></div>
        <div class="detail-cell"><div class="detail-k">Activity</div><div class="detail-v">${escapeHtml(inc.maintenanceActivity || "Unplanned outage (no enclosing maintenance)")}</div></div>
      </div>

      <div>
        <div class="subtable-title">Affected Cells</div>
        <div class="chip-list">
          ${(inc.affectedCellIds || []).map((cid) => `<span class="cell-chip">${escapeHtml(cid)}</span>`).join("")}
        </div>
      </div>

      <div>
        <div class="subtable-title">Cell-Level Outage Breakdown</div>
        <div class="inspector-mini-chart-box">
          <div class="inspector-mini-chart-wrap"><canvas id="inspector-mini-canvas"></canvas></div>
        </div>
      </div>

      <div>
        <div class="subtable-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th>Cell Inc.</th>
                <th>Cell ID</th>
                <th>Window (UTC)</th>
                <th>Down Int.</th>
                <th>Duration</th>
              </tr>
            </thead>
            <tbody>
              ${(inc.cellIncidents || [])
                .map(
                  (ci) => `
                <tr>
                  <td class="mono">${escapeHtml(ci.incidentId)}</td>
                  <td class="mono strong">${escapeHtml(ci.cellId)}</td>
                  <td class="mono">${escapeHtml(formatShortWindow(ci.startTimestamp, ci.endTimestamp))}</td>
                  <td class="mono">${ci.downIntervalCount}</td>
                  <td class="mono">${ci.durationMinutes}m</td>
                </tr>`
                )
                .join("")}
            </tbody>
          </table>
        </div>
      </div>
    `;

    renderIncidentMiniChart(inc);
  } else {
    const sc = getSearchFilteredSleeping().find((s) => s.cellId === state.selectedSleepingCellId);
    if (!sc) {
      el["inspector-kicker"].textContent = "Sleeping-Cell Inspector";
      el["inspector-title"].textContent = "Select a sleeping-cell suspect";
      el["inspector-badges"].innerHTML = "";
      el["inspector-empty"].classList.remove("hidden");
      el["inspector-content"].classList.add("hidden");
      el["inspector-content"].innerHTML = "";
      return;
    }

    const confClass = sc.confidence === "HIGH" ? "badge-red" : "badge-amber";
    el["inspector-kicker"].textContent = `Sleeping-Cell Inspector • ${sc.cluster} • ${sc.vendor}`;
    el["inspector-title"].textContent = `${sc.cellId} — Site ${sc.siteId}`;
    el["inspector-badges"].innerHTML = `
      <span class="badge ${confClass}">${escapeHtml(sc.confidence)} CONFIDENCE</span>
      <span class="badge badge-red">${Number(sc.trafficChangePercent).toFixed(2)}%</span>
    `;
    el["inspector-empty"].classList.add("hidden");
    el["inspector-content"].classList.remove("hidden");

    el["inspector-content"].innerHTML = `
      <div class="detail-grid">
        <div class="detail-cell"><div class="detail-k">Day 1 Traffic</div><div class="detail-v mono">${Number(sc.day1TrafficGb).toFixed(2)} GB (${Number(sc.day1AvgMbPerInterval).toFixed(2)} MB/int)</div></div>
        <div class="detail-cell"><div class="detail-k">Day 2 Traffic</div><div class="detail-v mono">${Number(sc.day2TrafficGb).toFixed(2)} GB (${Number(sc.trafficChangePercent).toFixed(2)}%)</div></div>
        <div class="detail-cell"><div class="detail-k">Busy Zero Intervals</div><div class="detail-v mono">${sc.busyZeroIntervals} / ${sc.totalAvailableZeroIntervals} total avail zeros</div></div>
        <div class="detail-cell"><div class="detail-k">Longest Consecutive Streak</div><div class="detail-v mono">${sc.maxConsecutiveZeroIntervals} intervals (${sc.maxConsecutiveZeroIntervals * 5} min)</div></div>
        <div class="detail-cell"><div class="detail-k">Zero Window (UTC)</div><div class="detail-v mono">${escapeHtml(formatShortWindow(sc.zeroWindowStart, sc.zeroWindowEnd))}</div></div>
        <div class="detail-cell"><div class="detail-k">Intervals &amp; Gaps</div><div class="detail-v mono">D1: ${sc.day1AvailableIntervals} • D2: ${sc.day2AvailableIntervals} • Missing: ${sc.missingDay2Intervals}</div></div>
      </div>

      <div>
        <div class="subtable-title">Day 1 vs Day 2 Traffic Comparison</div>
        <div class="inspector-mini-chart-box">
          <div class="inspector-mini-chart-wrap"><canvas id="inspector-mini-canvas"></canvas></div>
        </div>
      </div>

      <div>
        <div class="subtable-title">Confidence Rules &amp; Evidence</div>
        <div class="evidence-box">
          <div><strong>Rule:</strong> ${escapeHtml(sc.confidenceRules || "--")}</div>
          <div><strong>Reason:</strong> ${escapeHtml(sc.detectionReason || "--")}</div>
          <div><strong>Evidence:</strong> ${escapeHtml(sc.evidence || "--")}</div>
        </div>
      </div>

      <div>
        <div class="subtable-title">Zero-Traffic Streaks (Day 2 UTC)</div>
        <div class="subtable-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th>Start (UTC)</th>
                <th>End (UTC)</th>
                <th>Intervals</th>
                <th>Duration</th>
              </tr>
            </thead>
            <tbody>
              ${(sc.streaks || [])
                .map(
                  (st) => `
                <tr>
                  <td class="mono">${escapeHtml(formatUtcTimestamp(st.startTimestamp))}</td>
                  <td class="mono">${escapeHtml(formatUtcTimestamp(st.endTimestamp))}</td>
                  <td class="mono">${st.intervalCount}</td>
                  <td class="mono">${st.durationMinutes}m</td>
                </tr>`
                )
                .join("")}
            </tbody>
          </table>
        </div>
      </div>
    `;

    renderSleepingMiniChart(sc);
  }
}

function renderIncidentMiniChart(inc) {
  const canvas = document.getElementById("inspector-mini-canvas");
  if (!canvas || typeof Chart === "undefined") return;
  const cells = inc.cellIncidents || [];
  if (!cells.length) return;

  state.charts.inspectorMini = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels: cells.map((c) => c.cellId),
      datasets: [
        {
          label: "Outage Duration (min)",
          data: cells.map((c) => Number(c.durationMinutes) || 0),
          backgroundColor: inc.classification === "UNPLANNED" ? PALETTE.red : PALETTE.cyan,
          borderRadius: 4,
        },
        {
          label: "Consecutive Down Intervals",
          data: cells.map((c) => Number(c.downIntervalCount) || 0),
          backgroundColor: PALETTE.amber,
          borderRadius: 4,
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      scales: {
        y: { beginAtZero: true },
      },
    },
  });
}

function renderSleepingMiniChart(sc) {
  const canvas = document.getElementById("inspector-mini-canvas");
  if (!canvas || typeof Chart === "undefined") return;

  state.charts.inspectorMini = new Chart(canvas.getContext("2d"), {
    type: "bar",
    data: {
      labels: ["Day 1 Baseline (GB)", "Day 2 Observed (GB)"],
      datasets: [
        {
          label: `${sc.cellId} Traffic Volume (GB)`,
          data: [Number(sc.day1TrafficGb) || 0, Number(sc.day2TrafficGb) || 0],
          backgroundColor: [PALETTE.cyan, PALETTE.red],
          borderRadius: 5,
          barThickness: 28,
        },
      ],
    },
    options: {
      indexAxis: "y",
      responsive: true,
      maintainAspectRatio: false,
      plugins: { legend: { display: false } },
      scales: {
        x: { beginAtZero: true, title: { display: true, text: "Traffic (GB)" } },
      },
    },
  });
}

/* =========================================================================
   6. SHIFT HANDOVER SUMMARY, CSV EXPORTS, COPY & PRINT
   ========================================================================= */
function renderHandoverSummary() {
  const clean = state.analyticsSummary?.cleanReadings ?? 0;
  const totalGb = state.analyticsSummary?.totalTrafficGb ?? 0;
  const meanPrb = state.analyticsSummary?.meanPrbPercent ?? 0;
  const unplanned = state.incidentsAll.filter((i) => i.classification === "UNPLANNED").length;
  const planned = state.incidentsAll.length - unplanned;
  const suspectIds = state.sleepingAll.map((s) => s.cellId).join(", ") || "None";

  el["summary-status-tag"].textContent = clean > 0 ? "SNAPSHOT READY" : "AWAITING RUN";
  el["handover-summary-body"].innerHTML = `
    <div class="brief-card">
      <div class="brief-k">Canonical Readings &amp; Volume</div>
      <div class="brief-v">${clean ? `${clean.toLocaleString()} clean rows • ${Number(totalGb).toFixed(2)} GB` : "Not loaded"}</div>
    </div>
    <div class="brief-card">
      <div class="brief-k">Mean Normalized PRB</div>
      <div class="brief-v">${clean ? `${Number(meanPrb).toFixed(2)}% (CHARLIE scaled x100)` : "--"}</div>
    </div>
    <div class="brief-card">
      <div class="brief-k">Site Incidents (3+ Interval Rule)</div>
      <div class="brief-v">${state.incidentsAll.length} site-level (${unplanned} UNPLANNED / ${planned} PLANNED)</div>
    </div>
    <div class="brief-card">
      <div class="brief-k">Sleeping-Cell Suspects (${state.sleepingAll.length})</div>
      <div class="brief-v mono">${escapeHtml(suspectIds)}</div>
    </div>
  `;
}

function buildHandoverBriefText() {
  const clean = state.analyticsSummary?.cleanReadings ?? 0;
  const totalGb = state.analyticsSummary?.totalTrafficGb ?? 0;
  const meanPrb = state.analyticsSummary?.meanPrbPercent ?? 0;
  const unplannedList = state.incidentsAll.filter((i) => i.classification === "UNPLANNED");
  const plannedCount = state.incidentsAll.length - unplannedList.length;
  const pipe = state.pipelineStatus;

  const lines = [
    `=== NOC-3725 NIGHT-SHIFT HANDOVER BRIEF ===`,
    `Handover Reference : ${state.handoverRef}`,
    `Generated At (UTC) : ${new Date().toISOString()}`,
    `Pipeline Status    : ${pipe?.state || "READY"} (${pipe?.workers || 4} workers, ${pipe?.durationMs ?? "--"} ms, ${pipe?.rowsPerSecond ? Math.round(pipe.rowsPerSecond) : "--"} rows/sec)`,
    `Clean KPI Readings : ${clean.toLocaleString()}`,
    `Total Traffic (R3) : ${Number(totalGb).toFixed(2)} GB`,
    `Mean PRB (R7)      : ${Number(meanPrb).toFixed(2)}%`,
    `Site Incidents     : ${state.incidentsAll.length} total (${unplannedList.length} UNPLANNED, ${plannedCount} PLANNED)`,
    `Sleeping Suspects  : ${state.sleepingAll.length} (${state.sleepingAll.map((s) => `${s.cellId} ${Number(s.trafficChangePercent).toFixed(1)}% [${s.confidence}]`).join("; ") || "None"})`,
    ``,
    `Top Unplanned Site Incidents:`,
    ...unplannedList.slice(0, 8).map(
      (i) => ` - ${i.incidentId} | Site ${i.siteId} (${i.cluster}/${i.vendor}) | ${i.durationMinutes}m | Cells: ${(i.affectedCellIds || []).join(",")}`
    ),
  ];
  return lines.join("\n");
}

async function handleCopyHandoverSummary() {
  const text = buildHandoverBriefText();
  try {
    await navigator.clipboard.writeText(text);
    const original = el["copy-handover-btn"].textContent;
    el["copy-handover-btn"].textContent = "Copied!";
    showBanner("success", "Shift handover brief copied to clipboard.");
    setTimeout(() => {
      el["copy-handover-btn"].textContent = original;
    }, 1800);
  } catch (err) {
    showBanner("error", `Clipboard copy unavailable: ${err.message}`);
  }
}

function handlePrintHandover() {
  if (el["print-meta"]) {
    el["print-meta"].textContent = `Handover Ref: ${state.handoverRef} | Generated: ${new Date().toISOString()} | Clean Rows: ${(state.analyticsSummary?.cleanReadings ?? 0).toLocaleString()} | Site Incidents: ${state.incidentsAll.length} | Sleeping Suspects: ${state.sleepingAll.length}`;
  }
  window.print();
}

function csvCell(val) {
  const str = val === null || val === undefined ? "" : String(val);
  if (/[",\n\r]/.test(str)) {
    return `"${str.replace(/"/g, '""')}"`;
  }
  return str;
}

function downloadCsv(filename, headers, rows) {
  const csv = [headers.map(csvCell).join(","), ...rows.map((r) => r.map(csvCell).join(","))].join("\r\n");
  const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}

function exportIncidentsCsv() {
  const rows = getSearchFilteredIncidents();
  if (!rows.length) {
    showBanner("info", "No filtered incident records to export.");
    return;
  }
  const headers = [
    "handover_ref",
    "incident_id",
    "severity",
    "site_id",
    "cluster",
    "vendor",
    "start_timestamp_utc",
    "end_timestamp_utc",
    "duration_minutes",
    "classification",
    "maintenance_ticket",
    "affected_cells",
  ];
  const data = rows.map((inc) => [
    state.handoverRef,
    inc.incidentId,
    computeIncidentSeverity(inc),
    inc.siteId,
    inc.cluster,
    inc.vendor,
    inc.startTimestamp,
    inc.endTimestamp,
    inc.durationMinutes,
    inc.classification,
    inc.maintenanceTicket || "",
    (inc.affectedCellIds || []).join(";"),
  ]);
  downloadCsv("noc-3725-incidents-filtered.csv", headers, data);
  showBanner("success", `Exported ${rows.length} filtered incident record(s) to CSV.`);
}

function exportSleepingCsv() {
  const rows = getSearchFilteredSleeping();
  if (!rows.length) {
    showBanner("info", "No filtered sleeping-cell suspects to export.");
    return;
  }
  const headers = [
    "handover_ref",
    "cell_id",
    "site_id",
    "cluster",
    "vendor",
    "day1_traffic_gb",
    "day2_traffic_gb",
    "traffic_change_percent",
    "busy_zero_intervals",
    "max_consecutive_zero_intervals",
    "missing_day2_intervals",
    "confidence",
    "confidence_rules",
  ];
  const data = rows.map((sc) => [
    state.handoverRef,
    sc.cellId,
    sc.siteId,
    sc.cluster,
    sc.vendor,
    sc.day1TrafficGb,
    sc.day2TrafficGb,
    sc.trafficChangePercent,
    sc.busyZeroIntervals,
    sc.maxConsecutiveZeroIntervals,
    sc.missingDay2Intervals,
    sc.confidence,
    sc.confidenceRules,
  ]);
  downloadCsv("noc-3725-sleeping-cells-filtered.csv", headers, data);
  showBanner("success", `Exported ${rows.length} filtered sleeping-cell suspect(s) to CSV.`);
}

/* =========================================================================
   FORMATTING & SANITIZATION HELPERS
   ========================================================================= */
function round2(n) {
  return Math.round((Number(n) || 0) * 100) / 100;
}

function formatUtcTimestamp(ts) {
  if (!ts) return "--";
  const d = new Date(ts);
  if (Number.isNaN(d.getTime())) return String(ts);
  return d.toISOString().replace("T", " ").slice(0, 19) + "Z";
}

function formatShortHourUtc(ms) {
  const d = new Date(ms);
  if (Number.isNaN(d.getTime())) return "--";
  return d.toISOString().slice(5, 16).replace("T", " ") + "Z";
}

function formatShortWindow(startTs, endTs) {
  if (!startTs || !endTs) return "--";
  const s = new Date(startTs);
  const e = new Date(endTs);
  if (Number.isNaN(s.getTime()) || Number.isNaN(e.getTime())) return `${startTs} -> ${endTs}`;
  const sStr = s.toISOString().slice(5, 16).replace("T", " ");
  const eStr = e.toISOString().slice(11, 16);
  return `${sStr}..${eStr}Z`;
}

function escapeHtml(str) {
  if (str === null || str === undefined) return "";
  return String(str)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}
