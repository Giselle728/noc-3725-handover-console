const STORAGE_KEY_CELLS_ANALYZED = "noc3725_cells_analyzed";

const state = {
    health: null,
    pipelineStatus: null,
    analyticsSummary: null,
    incidentSummary: null,
    sleepingSummary: null,
    allIncidents: [],
    allSleeping: [],
    filteredIncidents: [],
    filteredSleeping: [],
    cellsAnalyzed: null,
    activeTab: "incidents",
    selected: null, // { type: "incident" | "sleeping", id: string }
    isRunning: false,
    charts: {
        networkHealth: null,
        vendorPrb: null,
        clusterImpact: null
    }
};

document.addEventListener("DOMContentLoaded", () => {
    bindEvents();
    loadDashboardData();
});

function bindEvents() {
    document.getElementById("run-analysis-btn").addEventListener("click", runAnalysis);
    document.getElementById("banner-close-btn").addEventListener("click", hideBanner);

    document.getElementById("tab-incidents").addEventListener("click", () => switchTab("incidents"));
    document.getElementById("tab-sleeping").addEventListener("click", () => switchTab("sleeping"));

    const searchInput = document.getElementById("search-input");
    const clusterSelect = document.getElementById("filter-cluster");
    const vendorSelect = document.getElementById("filter-vendor");
    const siteInput = document.getElementById("filter-site");
    const classSelect = document.getElementById("filter-classification");

    searchInput.addEventListener("input", renderActiveTable);
    clusterSelect.addEventListener("change", refreshFilteredTables);
    vendorSelect.addEventListener("change", refreshFilteredTables);
    classSelect.addEventListener("change", refreshFilteredTables);

    let siteTimer = null;
    siteInput.addEventListener("input", () => {
        clearTimeout(siteTimer);
        siteTimer = setTimeout(refreshFilteredTables, 200);
    });

    document.getElementById("clear-filters-btn").addEventListener("click", () => {
        searchInput.value = "";
        clusterSelect.value = "";
        vendorSelect.value = "";
        siteInput.value = "";
        classSelect.value = "";
        refreshFilteredTables();
    });
}

async function apiFetch(url, options = {}) {
    const response = await fetch(url, {
        headers: { Accept: "application/json", ...(options.headers || {}) },
        ...options
    });
    let payload = null;
    try {
        payload = await response.json();
    } catch {
        payload = null;
    }

    if (payload && payload.handover_ref) {
        updateHandoverRef(payload.handover_ref);
    }

    if (!response.ok) {
        const msg = payload?.error?.message || `HTTP ${response.status} ${response.statusText}`;
        const ref = payload?.handover_ref ? ` [${payload.handover_ref}]` : "";
        throw new Error(`${msg}${ref}`);
    }
    return payload;
}

function updateHandoverRef(ref) {
    document.getElementById("nav-handover-ref").textContent = ref;
    document.getElementById("summary-ref").textContent = ref;
    document.getElementById("footer-ref").textContent = ref;
}

async function runAnalysis() {
    if (state.isRunning) {
        return;
    }
    const workers = Number(document.getElementById("worker-count").value || 4);
    const runBtn = document.getElementById("run-analysis-btn");
    const workerSelect = document.getElementById("worker-count");

    state.isRunning = true;
    runBtn.disabled = true;
    workerSelect.disabled = true;
    runBtn.textContent = "Running...";

    try {
        setPipelineChip("RUNNING", "warn");
        showBanner("info", `Step 1/3: Streaming CSV ingestion with ${workers} worker(s)...`);
        const pipelineRes = await apiFetch(`/api/pipeline/run?workers=${encodeURIComponent(workers)}`, {
            method: "POST"
        });
        const pData = pipelineRes.data;

        showBanner("info", `Step 2/3: Detecting cell/site outages across ${formatInt(pData.cleanReadings)} clean readings...`);
        const incidentRes = await apiFetch("/api/incidents/detect", { method: "POST" });

        showBanner("info", "Step 3/3: Comparing Day 1 vs Day 2 baselines for sleeping-cell detection...");
        const sleepingRes = await apiFetch("/api/sleeping-cells/detect", { method: "POST" });

        state.cellsAnalyzed = sleepingRes.data?.cellsAnalyzed ?? null;
        persistCellsAnalyzed(pData.completedAt, state.cellsAnalyzed);

        await loadDashboardData();

        const incCount = incidentRes.data?.totalSiteIncidents ?? 0;
        const sleepCount = sleepingRes.data?.suspectCount ?? 0;
        showBanner(
            "ok",
            `Analysis complete (${formatInt(pData.rawRows)} raw → ${formatInt(pData.cleanReadings)} clean in ${formatInt(pData.durationMs)} ms): ${incCount} incidents, ${sleepCount} sleeping-cell suspects. [${pipelineRes.handover_ref}]`
        );
    } catch (err) {
        showBanner("danger", `Analysis failed: ${err.message}`);
        await loadDashboardData();
    } finally {
        state.isRunning = false;
        runBtn.disabled = false;
        workerSelect.disabled = false;
        runBtn.textContent = "Run Analysis";
    }
}

async function loadDashboardData() {
    try {
        const [healthRes, statusRes, analyticsRes, incSummaryRes, sleepSummaryRes, incidentsRes, sleepingRes] =
            await Promise.all([
                apiFetch("/api/health"),
                apiFetch("/api/pipeline/status"),
                apiFetch("/api/analytics/summary"),
                apiFetch("/api/incidents/summary"),
                apiFetch("/api/sleeping-cells/summary"),
                apiFetch("/api/incidents"),
                apiFetch("/api/sleeping-cells")
            ]);

        state.health = healthRes.data;
        state.pipelineStatus = statusRes.data;
        state.analyticsSummary = analyticsRes.data;
        state.incidentSummary = incSummaryRes.data;
        state.sleepingSummary = sleepSummaryRes.data;
        state.allIncidents = incidentsRes.data || [];
        state.allSleeping = sleepingRes.data || [];

        restoreCellsAnalyzed(state.pipelineStatus);

        populateClusterFilter();
        await refreshFilteredTables();

        renderTopNavigation();
        renderBentoOverview();
        renderAnalyticsSection();
    } catch (err) {
        setHealthChip("Unreachable", "danger");
        showBanner("danger", `Failed to load dashboard telemetry: ${err.message}`);
    }
}

async function refreshFilteredTables() {
    const cluster = document.getElementById("filter-cluster").value.trim();
    const vendor = document.getElementById("filter-vendor").value.trim();
    const site = document.getElementById("filter-site").value.trim();
    const classification = document.getElementById("filter-classification").value.trim();

    const incParams = new URLSearchParams();
    if (cluster) incParams.set("cluster", cluster);
    if (vendor) incParams.set("vendor", vendor);
    if (site) incParams.set("site", site);
    if (classification) incParams.set("classification", classification);

    const sleepParams = new URLSearchParams();
    if (cluster) sleepParams.set("cluster", cluster);
    if (vendor) sleepParams.set("vendor", vendor);
    if (site) sleepParams.set("site", site);

    try {
        const incQuery = incParams.toString() ? `?${incParams}` : "";
        const sleepQuery = sleepParams.toString() ? `?${sleepParams}` : "";

        const [incRes, sleepRes] = await Promise.all([
            apiFetch(`/api/incidents${incQuery}`),
            apiFetch(`/api/sleeping-cells${sleepQuery}`)
        ]);

        state.filteredIncidents = incRes.data || [];
        state.filteredSleeping = sleepRes.data || [];
        renderActiveTable();
    } catch (err) {
        showBanner("danger", `Filter query error: ${err.message}`);
    }
}

function renderTopNavigation() {
    const health = state.health;
    if (health) {
        const appUp = health.applicationStatus === "UP";
        const dbUp = health.databaseStatus === "UP";
        setHealthChip(appUp && dbUp ? "System: Online" : `System: ${health.applicationStatus}`, appUp && dbUp ? "ok" : "danger");
        document.getElementById("health-db-tag").textContent = `H2: ${health.databaseStatus}`;
    }

    const p = state.pipelineStatus;
    if (p) {
        const tone = p.state === "COMPLETED" ? "ok"
            : p.state === "RUNNING" ? "warn"
            : p.state === "FAILED" ? "danger"
            : "neutral";
        const detail = p.state === "COMPLETED"
            ? `Pipeline: ${p.state} (${formatInt(Math.round(p.rowsPerSecond))} rows/s)`
            : `Pipeline: ${p.state}`;
        setPipelineChip(detail, tone);

        document.getElementById("last-analysis-ts").textContent = p.completedAt
            ? formatTimestamp(p.completedAt)
            : "Not run";
    }
}

function setHealthChip(text, tone) {
    const chip = document.getElementById("health-chip");
    chip.dataset.tone = tone;
    document.getElementById("health-chip-text").textContent = text;
}

function setPipelineChip(text, tone) {
    const chip = document.getElementById("pipeline-chip");
    chip.dataset.tone = tone;
    document.getElementById("pipeline-chip-text").textContent = text;
}

function renderBentoOverview() {
    const analytics = state.analyticsSummary || {};
    const incSummary = state.incidentSummary || {};
    const sleepSummary = state.sleepingSummary || {};
    const pipeline = state.pipelineStatus || {};
    const hasData = (analytics.cleanReadings || 0) > 0;

    // Active cells
    const totalCellsEl = document.getElementById("kpi-total-cells");
    const totalCellsSub = document.getElementById("kpi-total-cells-sub");
    if (state.cellsAnalyzed !== null) {
        totalCellsEl.textContent = formatInt(state.cellsAnalyzed);
        totalCellsSub.textContent = "Active cells analyzed (decommissioned excluded)";
    } else if (hasData) {
        const impacted = countDistinctImpactedCells();
        totalCellsEl.textContent = formatInt(impacted);
        totalCellsSub.textContent = "Impacted cells (run analysis for active total)";
    } else {
        totalCellsEl.textContent = "--";
        totalCellsSub.textContent = "Awaiting pipeline & detection run";
    }

    // Readings
    document.getElementById("kpi-readings").textContent = hasData ? formatInt(analytics.cleanReadings) : "--";
    document.getElementById("kpi-readings-sub").textContent = pipeline.rawRows > 0
        ? `${formatInt(pipeline.rawRows)} raw rows streamed (${pipeline.workers}w)`
        : "Deduplicated clean readings";

    // Incidents
    document.getElementById("kpi-incidents").textContent = hasData ? formatInt(incSummary.totalIncidents || 0) : "--";
    document.getElementById("kpi-incidents-sub").textContent = hasData
        ? `${formatInt(incSummary.totalCellIncidents || 0)} cell-level outage streaks`
        : "Merged from cell outages";

    // Unplanned
    document.getElementById("kpi-unplanned").textContent = hasData ? formatInt(incSummary.unplannedIncidents || 0) : "--";
    document.getElementById("kpi-unplanned-sub").textContent = hasData
        ? `${formatInt(incSummary.plannedIncidents || 0)} planned within maintenance`
        : "Outside maintenance windows";

    // Sleeping cells
    document.getElementById("kpi-sleeping").textContent = hasData ? formatInt(sleepSummary.totalSuspects || 0) : "--";
    document.getElementById("kpi-sleeping-sub").textContent = hasData
        ? `${formatInt(sleepSummary.highConfidenceCount || 0)} HIGH / ${formatInt(sleepSummary.mediumConfidenceCount || 0)} MEDIUM confidence`
        : "Zero traffic while available";

    // Mean PRB
    document.getElementById("kpi-prb").textContent = analytics.meanPrbPercent != null
        ? `${analytics.meanPrbPercent.toFixed(2)}%`
        : "--";
    document.getElementById("kpi-prb-sub").textContent = hasData
        ? "Normalized 0–100% across all vendors"
        : "Normalized 0–100% scale";

    // Total Traffic
    document.getElementById("kpi-traffic").textContent = hasData
        ? `${formatNumber(analytics.totalTrafficGb, 2)} GB`
        : "--";
    document.getElementById("kpi-traffic-sub").textContent = hasData
        ? "Counter-delta total (1 GB = 10^9 bytes)"
        : "Decimal GB across clean readings";

    renderNetworkHealthChart(hasData);
}

function renderNetworkHealthChart(hasData) {
    const canvas = document.getElementById("network-health-chart");
    const sub = document.getElementById("health-viz-sub");
    if (typeof Chart === "undefined" || !canvas) {
        return;
    }

    if (state.charts.networkHealth) {
        state.charts.networkHealth.destroy();
    }

    const incCells = new Set();
    state.allIncidents.forEach((inc) => (inc.affectedCellIds || []).forEach((c) => incCells.add(c)));
    const sleepCells = new Set(state.allSleeping.map((s) => s.cellId));

    let labels = [];
    let values = [];
    let colors = [];

    if (!hasData) {
        sub.textContent = "Run analysis to compute cell distribution";
        labels = ["No telemetry"];
        values = [1];
        colors = ["rgba(100, 118, 148, 0.25)"];
    } else if (state.cellsAnalyzed !== null && state.cellsAnalyzed > 0) {
        const union = new Set([...incCells, ...sleepCells]);
        const healthy = Math.max(0, state.cellsAnalyzed - union.size);
        sub.textContent = `${healthy} healthy / ${incCells.size} incident-affected / ${sleepCells.size} sleeping`;
        labels = ["Healthy Active", "Incident Cells", "Sleeping Suspects"];
        values = [healthy, incCells.size, sleepCells.size];
        colors = ["#14b8a6", "#f59e0b", "#f43f5e"];
    } else {
        const planned = state.incidentSummary?.plannedIncidents || 0;
        const unplanned = state.incidentSummary?.unplannedIncidents || 0;
        const suspects = state.sleepingSummary?.totalSuspects || 0;
        sub.textContent = `${planned} planned, ${unplanned} unplanned, ${suspects} sleeping`;
        labels = ["Planned Incidents", "Unplanned Incidents", "Sleeping Suspects"];
        values = [planned, unplanned, suspects];
        colors = ["#22d3ee", "#f59e0b", "#f43f5e"];
    }

    state.charts.networkHealth = new Chart(canvas, {
        type: "doughnut",
        data: {
            labels,
            datasets: [{
                data: values,
                backgroundColor: colors,
                borderColor: "#111b2e",
                borderWidth: 2
            }]
        },
        options: {
            responsive: true,
            maintainAspectRatio: false,
            cutout: "64%",
            plugins: {
                legend: {
                    position: "right",
                    labels: {
                        color: "#98a9c4",
                        boxWidth: 10,
                        font: { size: 11 }
                    }
                },
                tooltip: {
                    enabled: hasData
                }
            }
        }
    });
}

function switchTab(tab) {
    state.activeTab = tab;
    document.getElementById("tab-incidents").classList.toggle("active", tab === "incidents");
    document.getElementById("tab-sleeping").classList.toggle("active", tab === "sleeping");
    document.getElementById("tab-incidents").setAttribute("aria-selected", String(tab === "incidents"));
    document.getElementById("tab-sleeping").setAttribute("aria-selected", String(tab === "sleeping"));

    document.getElementById("filter-classification").classList.toggle("hidden", tab !== "incidents");
    renderActiveTable();
}

function populateClusterFilter() {
    const select = document.getElementById("filter-cluster");
    const current = select.value;
    const clusters = new Set();
    state.allIncidents.forEach((i) => clusters.add(i.cluster));
    state.allSleeping.forEach((s) => clusters.add(s.cluster));

    select.replaceChildren(new Option("All Clusters", ""));
    [...clusters].sort().forEach((cl) => select.appendChild(new Option(cl, cl)));
    if ([...clusters].includes(current)) {
        select.value = current;
    }
}

function renderActiveTable() {
    const query = document.getElementById("search-input").value.trim().toLowerCase();

    const matchedIncidents = state.filteredIncidents.filter((inc) => {
        if (!query) return true;
        const haystack = [
            inc.incidentId, inc.siteId, inc.cluster, inc.vendor,
            inc.classification, inc.maintenanceTicket, ...(inc.affectedCellIds || [])
        ].filter(Boolean).join(" ").toLowerCase();
        return haystack.includes(query);
    });

    const matchedSleeping = state.filteredSleeping.filter((s) => {
        if (!query) return true;
        const haystack = [s.cellId, s.siteId, s.cluster, s.vendor, s.confidence].filter(Boolean).join(" ").toLowerCase();
        return haystack.includes(query);
    });

    document.getElementById("tab-incidents-count").textContent = String(matchedIncidents.length);
    document.getElementById("tab-sleeping-count").textContent = String(matchedSleeping.length);

    const incTable = document.getElementById("incidents-table");
    const sleepTable = document.getElementById("sleeping-table");
    const stateBox = document.getElementById("left-state-box");

    if (state.activeTab === "incidents") {
        sleepTable.classList.add("hidden");
        if (matchedIncidents.length === 0) {
            incTable.classList.add("hidden");
            stateBox.classList.remove("hidden");
            stateBox.textContent = (state.analyticsSummary?.cleanReadings || 0) === 0
                ? "Run Analysis to ingest CSV datasets and detect incidents & sleeping cells."
                : "No incidents match the current search/filter criteria.";
        } else {
            stateBox.classList.add("hidden");
            incTable.classList.remove("hidden");
            renderIncidentsRows(matchedIncidents);
            ensureSelection("incident", matchedIncidents, (i) => i.incidentId);
        }
    } else {
        incTable.classList.add("hidden");
        if (matchedSleeping.length === 0) {
            sleepTable.classList.add("hidden");
            stateBox.classList.remove("hidden");
            stateBox.textContent = (state.analyticsSummary?.cleanReadings || 0) === 0
                ? "Run Analysis to ingest CSV datasets and detect incidents & sleeping cells."
                : "No sleeping-cell suspects match the current search/filter criteria.";
        } else {
            stateBox.classList.add("hidden");
            sleepTable.classList.remove("hidden");
            renderSleepingRows(matchedSleeping);
            ensureSelection("sleeping", matchedSleeping, (s) => s.cellId);
        }
    }
}

function renderIncidentsRows(incidents) {
    const tbody = document.getElementById("incidents-tbody");
    tbody.replaceChildren();

    incidents.forEach((inc) => {
        const tr = document.createElement("tr");
        if (state.selected?.type === "incident" && state.selected.id === inc.incidentId) {
            tr.classList.add("selected");
        }
        tr.addEventListener("click", () => {
            state.selected = { type: "incident", id: inc.incidentId };
            renderActiveTable();
            renderInspector();
        });

        const badgeClass = inc.classification === "PLANNED" ? "badge-teal" : "badge-red";
        const windowStr = `${formatShortUtc(inc.startTimestamp)} → ${formatTimeUtc(inc.endTimestamp)}`;

        tr.append(
            td(inc.incidentId, "mono"),
            td(inc.siteId, "mono"),
            td(inc.cluster, "mono"),
            td(inc.vendor),
            td(windowStr, "mono tabular"),
            td(`${inc.durationMinutes}m`, "tabular"),
            td(String((inc.affectedCellIds || []).length), "tabular"),
            tdBadge(inc.classification, badgeClass)
        );
        tbody.appendChild(tr);
    });
}

function renderSleepingRows(suspects) {
    const tbody = document.getElementById("sleeping-tbody");
    tbody.replaceChildren();

    suspects.forEach((s) => {
        const tr = document.createElement("tr");
        if (state.selected?.type === "sleeping" && state.selected.id === s.cellId) {
            tr.classList.add("selected");
        }
        tr.addEventListener("click", () => {
            state.selected = { type: "sleeping", id: s.cellId };
            renderActiveTable();
            renderInspector();
        });

        const confBadge = s.confidence === "HIGH" ? "badge-red" : "badge-amber";

        tr.append(
            td(s.cellId, "mono"),
            td(s.siteId, "mono"),
            td(s.cluster, "mono"),
            td(s.vendor),
            td(s.day1TrafficGb.toFixed(2), "tabular"),
            td(s.day2TrafficGb.toFixed(2), "tabular"),
            td(`${s.trafficChangePercent.toFixed(2)}%`, "tabular tone-danger"),
            td(`${s.busyZeroIntervals} (${s.maxConsecutiveZeroIntervals} streak)`, "tabular"),
            tdBadge(s.confidence, confBadge)
        );
        tbody.appendChild(tr);
    });
}

function ensureSelection(type, list, getId) {
    if (state.selected?.type === type && list.some((item) => getId(item) === state.selected.id)) {
        renderInspector();
        return;
    }
    if (list.length > 0) {
        state.selected = { type, id: getId(list[0]) };
        // Highlight newly selected first row
        const tbodyId = type === "incident" ? "incidents-tbody" : "sleeping-tbody";
        const firstRow = document.querySelector(`#${tbodyId} tr`);
        if (firstRow) firstRow.classList.add("selected");
        renderInspector();
    }
}

function renderInspector() {
    const emptyBox = document.getElementById("inspector-empty");
    const contentBox = document.getElementById("inspector-content");
    const kicker = document.getElementById("inspector-kicker");
    const title = document.getElementById("inspector-title");
    const badge = document.getElementById("inspector-badge");

    if (!state.selected) {
        emptyBox.classList.remove("hidden");
        contentBox.classList.add("hidden");
        kicker.textContent = "Inspector";
        title.textContent = "Select an incident or sleeping cell";
        badge.classList.add("hidden");
        return;
    }

    if (state.selected.type === "incident") {
        const inc = state.allIncidents.find((i) => i.incidentId === state.selected.id)
            || state.filteredIncidents.find((i) => i.incidentId === state.selected.id);
        if (!inc) {
            state.selected = null;
            renderInspector();
            return;
        }
        emptyBox.classList.add("hidden");
        contentBox.classList.remove("hidden");
        kicker.textContent = "Site Outage Incident";
        title.textContent = `${inc.incidentId} — ${inc.siteId}`;
        badge.textContent = inc.classification;
        badge.className = `badge ${inc.classification === "PLANNED" ? "badge-teal" : "badge-red"}`;
        badge.classList.remove("hidden");
        renderIncidentInspector(contentBox, inc);
    } else {
        const s = state.allSleeping.find((x) => x.cellId === state.selected.id)
            || state.filteredSleeping.find((x) => x.cellId === state.selected.id);
        if (!s) {
            state.selected = null;
            renderInspector();
            return;
        }
        emptyBox.classList.add("hidden");
        contentBox.classList.remove("hidden");
        kicker.textContent = "Sleeping-Cell Suspect";
        title.textContent = `${s.cellId} (${s.siteId})`;
        badge.textContent = `${s.confidence} CONFIDENCE`;
        badge.className = `badge ${s.confidence === "HIGH" ? "badge-red" : "badge-amber"}`;
        badge.classList.remove("hidden");
        renderSleepingInspector(contentBox, s);
    }
}

function renderIncidentInspector(container, inc) {
    container.replaceChildren();

    const grid = document.createElement("div");
    grid.className = "detail-grid";
    grid.append(
        detailCell("Site / Cluster", `${inc.siteId} / ${inc.cluster}`, true),
        detailCell("Vendor", inc.vendor, false),
        detailCell("Start Timestamp", inc.startTimestamp, true),
        detailCell("End Timestamp (Exclusive)", inc.endTimestamp, true),
        detailCell("Duration", `${inc.durationMinutes} minutes`, true),
        detailCell(
            "Maintenance Ticket",
            inc.maintenanceTicket ? `${inc.maintenanceTicket} (${inc.maintenanceActivity || "Planned"})` : "None (UNPLANNED)",
            Boolean(inc.maintenanceTicket)
        )
    );
    container.appendChild(grid);

    // Affected cell IDs
    const chipsWrap = document.createElement("div");
    const chipsLabel = document.createElement("div");
    chipsLabel.className = "subtable-title";
    chipsLabel.textContent = `Affected Cells (${(inc.affectedCellIds || []).length})`;
    const chipList = document.createElement("div");
    chipList.className = "chip-list";
    (inc.affectedCellIds || []).forEach((cid) => {
        const chip = document.createElement("span");
        chip.className = "cell-chip";
        chip.textContent = cid;
        chipList.appendChild(chip);
    });
    chipsWrap.append(chipsLabel, chipList);
    container.appendChild(chipsWrap);

    // Underlying cell-level incidents table
    const tableWrap = document.createElement("div");
    const tLabel = document.createElement("div");
    tLabel.className = "subtable-title";
    tLabel.textContent = `Underlying Cell-Level Incidents (${(inc.cellIncidents || []).length})`;

    const box = document.createElement("div");
    box.className = "subtable-wrap";
    const table = document.createElement("table");
    table.className = "data-table";
    table.innerHTML = "<thead><tr><th>Cell ID</th><th>Start (UTC)</th><th>End (UTC)</th><th>Dur</th><th>Down Slots</th></tr></thead>";
    const tbody = document.createElement("tbody");
    (inc.cellIncidents || []).forEach((ci) => {
        const tr = document.createElement("tr");
        tr.append(
            td(ci.cellId, "mono"),
            td(formatShortUtc(ci.startTimestamp), "mono tabular"),
            td(formatShortUtc(ci.endTimestamp), "mono tabular"),
            td(`${ci.durationMinutes}m`, "tabular"),
            td(String(ci.downIntervalCount), "tabular")
        );
        tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    box.appendChild(table);
    tableWrap.append(tLabel, box);
    container.appendChild(tableWrap);
}

function renderSleepingInspector(container, s) {
    container.replaceChildren();

    const grid = document.createElement("div");
    grid.className = "detail-grid";
    grid.append(
        detailCell("Site / Cluster / Vendor", `${s.siteId} / ${s.cluster} / ${s.vendor}`, true),
        detailCell("Traffic Change (D1 → D2)", `${s.day1TrafficGb.toFixed(2)} GB → ${s.day2TrafficGb.toFixed(2)} GB (${s.trafficChangePercent.toFixed(2)}%)`, true),
        detailCell("Day 1 Avg Baseline", `${s.day1AvgMbPerInterval.toFixed(2)} MB / 5m`, true),
        detailCell("Busy Zero Intervals", `${s.busyZeroIntervals} busy (${s.totalAvailableZeroIntervals} total avail zero)`, true),
        detailCell("Longest Consecutive Streak", `${s.maxConsecutiveZeroIntervals} intervals (${s.maxConsecutiveZeroIntervals * 5} min)`, true),
        detailCell("Missing Day 2 Intervals", String(s.missingDay2Intervals), true),
        detailCell("Available Intervals Analyzed", `${s.availableIntervalsAnalyzed} (${s.day1AvailableIntervals} D1 + ${s.day2AvailableIntervals} D2)`, true),
        detailCell("Zero Window (UTC)", s.zeroWindowStart ? `${formatShortUtc(s.zeroWindowStart)} → ${formatShortUtc(s.zeroWindowEnd)}` : "--", true)
    );
    container.appendChild(grid);

    const evidenceBox = document.createElement("div");
    evidenceBox.className = "evidence-box";
    const reasonTitle = document.createElement("strong");
    reasonTitle.textContent = "Detection Reason & Rule";
    const reasonText = document.createElement("div");
    reasonText.textContent = s.detectionReason;
    const ruleText = document.createElement("div");
    ruleText.className = "mono";
    ruleText.textContent = s.confidenceRules;
    const evTitle = document.createElement("strong");
    evTitle.textContent = "Computed Evidence";
    const evText = document.createElement("div");
    evText.textContent = s.evidence;
    evidenceBox.append(reasonTitle, reasonText, ruleText, evTitle, evText);
    container.appendChild(evidenceBox);

    // Consecutive Streaks Table
    const streaksWrap = document.createElement("div");
    const sLabel = document.createElement("div");
    sLabel.className = "subtable-title";
    sLabel.textContent = `Consecutive Zero-Traffic Streaks (${(s.streaks || []).length})`;
    const box = document.createElement("div");
    box.className = "subtable-wrap";
    const table = document.createElement("table");
    table.className = "data-table";
    table.innerHTML = "<thead><tr><th>#</th><th>Start (UTC)</th><th>End (UTC)</th><th>Intervals</th><th>Duration</th></tr></thead>";
    const tbody = document.createElement("tbody");
    (s.streaks || []).forEach((st, idx) => {
        const tr = document.createElement("tr");
        tr.append(
            td(String(idx + 1), "tabular"),
            td(formatShortUtc(st.startTimestamp), "mono tabular"),
            td(formatShortUtc(st.endTimestamp), "mono tabular"),
            td(String(st.intervalCount), "tabular"),
            td(`${st.durationMinutes} min`, "tabular")
        );
        tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    box.appendChild(table);
    streaksWrap.append(sLabel, box);
    container.appendChild(streaksWrap);
}

function renderAnalyticsSection() {
    renderVendorPrbSection();
    renderClusterImpactSection();
    renderHandoverSummaryCard();
}

function renderVendorPrbSection() {
    const stats = state.analyticsSummary?.vendorPrbStats || [];
    const canvas = document.getElementById("vendor-prb-chart");
    const emptyEl = document.getElementById("vendor-chart-empty");
    const tableWrap = document.getElementById("vendor-stats-table-wrap");

    if (state.charts.vendorPrb) {
        state.charts.vendorPrb.destroy();
    }

    if (stats.length === 0) {
        emptyEl.classList.remove("hidden");
        tableWrap.replaceChildren();
        return;
    }

    emptyEl.classList.add("hidden");
    if (typeof Chart !== "undefined" && canvas) {
        state.charts.vendorPrb = new Chart(canvas, {
            type: "bar",
            data: {
                labels: stats.map((v) => `${v.vendor} (${v.scale})`),
                datasets: [{
                    label: "Normalized Mean PRB (%)",
                    data: stats.map((v) => v.normalizedMean ?? 0),
                    backgroundColor: ["rgba(34, 211, 238, 0.55)", "rgba(20, 184, 166, 0.55)", "rgba(245, 158, 11, 0.55)"],
                    borderColor: ["#22d3ee", "#14b8a6", "#f59e0b"],
                    borderWidth: 1
                }]
            },
            options: {
                responsive: true,
                maintainAspectRatio: false,
                plugins: {
                    legend: { display: false }
                },
                scales: {
                    x: {
                        grid: { color: "rgba(34, 50, 77, 0.55)" },
                        ticks: { color: "#98a9c4", font: { size: 11 } }
                    },
                    y: {
                        beginAtZero: true,
                        suggestedMax: 60,
                        grid: { color: "rgba(34, 50, 77, 0.55)" },
                        ticks: { color: "#98a9c4", callback: (v) => `${v}%` }
                    }
                }
            }
        });
    }

    const table = document.createElement("table");
    table.className = "data-table";
    table.innerHTML = "<thead><tr><th>Vendor</th><th>Scale</th><th>Raw P50</th><th>Raw Max</th><th>Norm Mean</th><th>Nulls</th></tr></thead>";
    const tbody = document.createElement("tbody");
    stats.forEach((v) => {
        const tr = document.createElement("tr");
        const scaleBadge = v.scale === "0..1" ? "badge-amber" : "badge-cyan";
        tr.append(
            td(v.vendor, "mono"),
            tdBadge(v.scale, scaleBadge),
            td(v.rawP50 != null ? v.rawP50.toFixed(4) : "--", "tabular mono"),
            td(v.rawMax != null ? v.rawMax.toFixed(3) : "--", "tabular mono"),
            td(v.normalizedMean != null ? `${v.normalizedMean.toFixed(2)}%` : "--", "tabular"),
            td(formatInt(v.nullCount), "tabular")
        );
        tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    tableWrap.replaceChildren(table);
}

function renderClusterImpactSection() {
    const canvas = document.getElementById("cluster-impact-chart");
    const emptyEl = document.getElementById("cluster-chart-empty");
    const grid = document.getElementById("cluster-status-grid");

    if (state.charts.clusterImpact) {
        state.charts.clusterImpact.destroy();
    }

    const byCluster = new Map();
    const ensureCluster = (cl) => {
        if (!byCluster.has(cl)) {
            byCluster.set(cl, { cluster: cl, unplanned: 0, planned: 0, sleeping: 0, affectedCells: new Set() });
        }
        return byCluster.get(cl);
    };

    state.allIncidents.forEach((inc) => {
        const entry = ensureCluster(inc.cluster);
        if (inc.classification === "UNPLANNED") entry.unplanned++;
        else entry.planned++;
        (inc.affectedCellIds || []).forEach((c) => entry.affectedCells.add(c));
    });

    state.allSleeping.forEach((s) => {
        const entry = ensureCluster(s.cluster);
        entry.sleeping++;
        entry.affectedCells.add(s.cellId);
    });

    const clusters = [...byCluster.values()].sort((a, b) => a.cluster.localeCompare(b.cluster));
    if (clusters.length === 0) {
        emptyEl.classList.remove("hidden");
        grid.replaceChildren();
        return;
    }

    emptyEl.classList.add("hidden");
    if (typeof Chart !== "undefined" && canvas) {
        state.charts.clusterImpact = new Chart(canvas, {
            type: "bar",
            data: {
                labels: clusters.map((c) => c.cluster),
                datasets: [
                    {
                        label: "Unplanned Incidents",
                        data: clusters.map((c) => c.unplanned),
                        backgroundColor: "rgba(244, 63, 94, 0.72)"
                    },
                    {
                        label: "Planned Incidents",
                        data: clusters.map((c) => c.planned),
                        backgroundColor: "rgba(34, 211, 238, 0.68)"
                    },
                    {
                        label: "Sleeping Suspects",
                        data: clusters.map((c) => c.sleeping),
                        backgroundColor: "rgba(245, 158, 11, 0.78)"
                    }
                ]
            },
            options: {
                responsive: true,
                maintainAspectRatio: false,
                plugins: {
                    legend: {
                        labels: { color: "#98a9c4", boxWidth: 10, font: { size: 11 } }
                    }
                },
                scales: {
                    x: {
                        stacked: true,
                        grid: { color: "rgba(34, 50, 77, 0.55)" },
                        ticks: { color: "#98a9c4", font: { size: 11 } }
                    },
                    y: {
                        stacked: true,
                        beginAtZero: true,
                        grid: { color: "rgba(34, 50, 77, 0.55)" },
                        ticks: { color: "#98a9c4", stepSize: 1 }
                    }
                }
            }
        });
    }

    grid.replaceChildren();
    clusters.forEach((c) => {
        const tile = document.createElement("div");
        tile.className = "cluster-tile";
        tile.dataset.severity = (c.unplanned > 0 || c.sleeping > 0) ? "danger"
            : c.planned > 0 ? "warn"
            : "ok";

        const head = document.createElement("div");
        head.className = "cluster-tile-head";
        const nameSpan = document.createElement("span");
        nameSpan.textContent = c.cluster;
        const countSpan = document.createElement("span");
        countSpan.textContent = `${c.affectedCells.size}c`;
        head.append(nameSpan, countSpan);

        const meta = document.createElement("div");
        meta.className = "cluster-tile-meta";
        meta.textContent = `${c.unplanned}U / ${c.planned}P / ${c.sleeping}S`;

        tile.append(head, meta);
        grid.appendChild(tile);
    });
}

function renderHandoverSummaryCard() {
    const body = document.getElementById("handover-summary-body");
    const statusTag = document.getElementById("summary-status-tag");
    const analytics = state.analyticsSummary;
    const pipeline = state.pipelineStatus;
    const inc = state.incidentSummary;
    const sleep = state.sleepingSummary;

    if (!analytics || !analytics.cleanReadings) {
        statusTag.textContent = "STANDBY";
        body.innerHTML = '<div class="state-box">Run Analysis to populate the night-shift handover summary.</div>';
        return;
    }

    statusTag.textContent = pipeline?.state || "READY";
    body.replaceChildren();

    const longestUnplanned = state.allIncidents
        .filter((i) => i.classification === "UNPLANNED")
        .sort((a, b) => b.durationMinutes - a.durationMinutes)[0];

    const topSuspect = state.allSleeping[0];

    const rows = [
        ["Pipeline Throughput", pipeline?.rowsPerSecond ? `${formatInt(Math.round(pipeline.rowsPerSecond))} rows/sec (${pipeline.durationMs} ms)` : "--"],
        ["Clean Readings / Traffic", `${formatInt(analytics.cleanReadings)} readings · ${formatNumber(analytics.totalTrafficGb, 2)} GB`],
        ["Mean Normalized PRB", analytics.meanPrbPercent != null ? `${analytics.meanPrbPercent.toFixed(2)}%` : "--"],
        ["Outage Summary", `${inc?.totalIncidents || 0} site incidents (${inc?.unplannedIncidents || 0} unplanned, ${inc?.plannedIncidents || 0} planned)`],
        ["Longest Unplanned Outage", longestUnplanned ? `${longestUnplanned.incidentId} (${longestUnplanned.siteId}, ${longestUnplanned.durationMinutes}m)` : "None"],
        ["Sleeping-Cell Suspects", `${sleep?.totalSuspects || 0} suspects (${sleep?.totalBusyZeroIntervals || 0} busy zero-traffic slots)`],
        ["Top Sleeping Suspect", topSuspect ? `${topSuspect.cellId} (${topSuspect.busyZeroIntervals} slots, ${topSuspect.trafficChangePercent.toFixed(2)}%)` : "None"]
    ];

    rows.forEach(([k, v]) => {
        const row = document.createElement("div");
        row.className = "brief-row";
        const keyEl = document.createElement("span");
        keyEl.className = "brief-k";
        keyEl.textContent = k;
        const valEl = document.createElement("span");
        valEl.className = "brief-v tabular";
        valEl.textContent = v;
        row.append(keyEl, valEl);
        body.appendChild(row);
    });
}

function countDistinctImpactedCells() {
    const ids = new Set();
    state.allIncidents.forEach((inc) => (inc.affectedCellIds || []).forEach((c) => ids.add(c)));
    state.allSleeping.forEach((s) => ids.add(s.cellId));
    return ids.size;
}

function persistCellsAnalyzed(completedAt, count) {
    if (!completedAt || count == null) return;
    try {
        sessionStorage.setItem(STORAGE_KEY_CELLS_ANALYZED, JSON.stringify({ completedAt, count }));
    } catch {
        // ignore storage errors
    }
}

function restoreCellsAnalyzed(pipelineStatus) {
    if (!pipelineStatus || pipelineStatus.state === "IDLE") {
        state.cellsAnalyzed = null;
        return;
    }
    try {
        const raw = sessionStorage.getItem(STORAGE_KEY_CELLS_ANALYZED);
        if (!raw) return;
        const parsed = JSON.parse(raw);
        if (parsed.completedAt === pipelineStatus.completedAt) {
            state.cellsAnalyzed = parsed.count;
        }
    } catch {
        // ignore storage errors
    }
}

function showBanner(tone, message) {
    const banner = document.getElementById("global-banner");
    banner.dataset.tone = tone;
    document.getElementById("global-banner-text").textContent = message;
    banner.classList.remove("hidden");
}

function hideBanner() {
    document.getElementById("global-banner").classList.add("hidden");
}

function td(text, className = "") {
    const el = document.createElement("td");
    el.textContent = text;
    if (className) el.className = className;
    return el;
}

function tdBadge(text, badgeClass) {
    const el = document.createElement("td");
    const span = document.createElement("span");
    span.className = `badge ${badgeClass}`;
    span.textContent = text;
    el.appendChild(span);
    return el;
}

function detailCell(label, value, isMono = false) {
    const box = document.createElement("div");
    box.className = "detail-cell";
    const k = document.createElement("div");
    k.className = "detail-k";
    k.textContent = label;
    const v = document.createElement("div");
    v.className = isMono ? "detail-v mono tabular" : "detail-v";
    v.textContent = value;
    box.append(k, v);
    return box;
}

function formatInt(num) {
    return Number(num || 0).toLocaleString("en-US");
}

function formatNumber(num, decimals = 2) {
    return Number(num || 0).toLocaleString("en-US", {
        minimumFractionDigits: decimals,
        maximumFractionDigits: decimals
    });
}

function formatTimestamp(isoStr) {
    if (!isoStr) return "--";
    return isoStr.replace("T", " ").replace(/\.\d+Z$/, "Z");
}

function formatShortUtc(isoStr) {
    if (!isoStr) return "--";
    // e.g. "12-08 03:55"
    return isoStr.slice(5, 16).replace("T", " ");
}

function formatTimeUtc(isoStr) {
    if (!isoStr) return "--";
    return isoStr.slice(11, 16);
}
