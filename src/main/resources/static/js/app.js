document.addEventListener("DOMContentLoaded", () => {
    const refreshBtn = document.getElementById("refresh-health-btn");
    if (refreshBtn) {
        refreshBtn.addEventListener("click", fetchHealthStatus);
    }

    initChartShells();
    fetchHealthStatus();
});

async function fetchHealthStatus() {
    const pill = document.getElementById("health-pill");
    const pillText = document.getElementById("health-pill-text");
    const handoverRefEl = document.getElementById("handover-ref");
    const appStatusEl = document.getElementById("app-status");
    const dbStatusEl = document.getElementById("db-status");
    const timestampEl = document.getElementById("health-timestamp");
    const datasetListEl = document.getElementById("dataset-list");
    const jsonViewerEl = document.getElementById("health-json");

    pill.dataset.state = "loading";
    pillText.textContent = "Checking system health...";

    try {
        const response = await fetch("/api/health", {
            headers: { Accept: "application/json" }
        });
        const payload = await response.json();

        jsonViewerEl.textContent = JSON.stringify(payload, null, 2);

        handoverRefEl.textContent = payload.handover_ref || "--";

        const data = payload.data || {};
        const appStatus = data.applicationStatus || "UNKNOWN";
        const dbStatus = data.databaseStatus || "UNKNOWN";

        appStatusEl.textContent = appStatus;
        appStatusEl.className = "card-value " + (appStatus === "UP" ? "state-up" : "state-down");

        dbStatusEl.textContent = dbStatus;
        dbStatusEl.className = "card-value " + (dbStatus === "UP" ? "state-up" : "state-down");

        timestampEl.textContent = payload.timestamp
            ? `Last checked: ${new Date(payload.timestamp).toLocaleString()}`
            : "Last checked: --";

        if (response.ok && appStatus === "UP") {
            pill.dataset.state = "up";
            pillText.textContent = "System Online";
        } else {
            pill.dataset.state = "down";
            pillText.textContent = `Degraded (${appStatus})`;
        }

        renderExpectedDatasets(datasetListEl, data.expectedDatasets || []);
    } catch (err) {
        pill.dataset.state = "down";
        pillText.textContent = "Health Check Unreachable";
        appStatusEl.textContent = "UNREACHABLE";
        appStatusEl.className = "card-value state-down";
        dbStatusEl.textContent = "UNKNOWN";
        dbStatusEl.className = "card-value state-down";
        jsonViewerEl.textContent = `Request failed: ${err.message}`;
    }
}

function renderExpectedDatasets(container, datasets) {
    if (!Array.isArray(datasets) || datasets.length === 0) {
        container.innerHTML = '<div class="empty-note">No dataset definitions reported.</div>';
        return;
    }

    container.replaceChildren();
    datasets.forEach((ds) => {
        const item = document.createElement("div");
        item.className = "dataset-item";

        const info = document.createElement("div");
        const name = document.createElement("div");
        name.className = "dataset-name";
        name.textContent = ds.filename;

        const desc = document.createElement("div");
        desc.className = "dataset-desc";
        desc.textContent = ds.description;

        info.appendChild(name);
        info.appendChild(desc);

        const badge = document.createElement("span");
        badge.className = "dataset-badge";
        badge.textContent = ds.ingestionStatus;

        item.appendChild(info);
        item.appendChild(badge);
        container.appendChild(item);
    });
}

function initChartShells() {
    if (typeof Chart === "undefined") {
        return;
    }

    const commonOptions = {
        responsive: true,
        maintainAspectRatio: false,
        plugins: {
            legend: {
                display: false
            },
            tooltip: {
                enabled: false
            }
        },
        scales: {
            x: {
                grid: {
                    color: "rgba(31, 43, 66, 0.7)"
                },
                ticks: {
                    color: "#64748b"
                }
            },
            y: {
                beginAtZero: true,
                suggestedMax: 100,
                grid: {
                    color: "rgba(31, 43, 66, 0.7)"
                },
                ticks: {
                    color: "#64748b"
                }
            }
        }
    };

    const kpiCanvas = document.getElementById("kpi-trend-chart");
    if (kpiCanvas) {
        new Chart(kpiCanvas, {
            type: "line",
            data: {
                labels: [],
                datasets: [
                    {
                        label: "KPI Trend",
                        data: [],
                        borderColor: "#38bdf8",
                        borderWidth: 2
                    }
                ]
            },
            options: commonOptions
        });
    }

    const maintenanceCanvas = document.getElementById("maintenance-impact-chart");
    if (maintenanceCanvas) {
        new Chart(maintenanceCanvas, {
            type: "bar",
            data: {
                labels: [],
                datasets: [
                    {
                        label: "Maintenance Windows",
                        data: [],
                        backgroundColor: "rgba(56, 189, 248, 0.35)",
                        borderColor: "#38bdf8",
                        borderWidth: 1
                    }
                ]
            },
            options: commonOptions
        });
    }
}
