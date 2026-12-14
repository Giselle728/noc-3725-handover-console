package com.noc.handover.model;

/**
 * Unparsed CSV string tuple passed from the reader thread to worker threads
 * via the bounded ArrayBlockingQueue. Uses reference identity on POISON_PILL
 * to signal worker shutdown.
 */
public final class RawKpiRecord {

    public static final RawKpiRecord POISON_PILL = new RawKpiRecord(
            null, null, null, null, null, null, null, null, null
    );

    private final String ingestSeq;
    private final String ts;
    private final String cellId;
    private final String dlBytesTotal;
    private final String prbUtil;
    private final String rrcConn;
    private final String dropCalls;
    private final String callAttempts;
    private final String availSec;

    public RawKpiRecord(
            String ingestSeq,
            String ts,
            String cellId,
            String dlBytesTotal,
            String prbUtil,
            String rrcConn,
            String dropCalls,
            String callAttempts,
            String availSec
    ) {
        this.ingestSeq = ingestSeq;
        this.ts = ts;
        this.cellId = cellId;
        this.dlBytesTotal = dlBytesTotal;
        this.prbUtil = prbUtil;
        this.rrcConn = rrcConn;
        this.dropCalls = dropCalls;
        this.callAttempts = callAttempts;
        this.availSec = availSec;
    }

    public String getIngestSeq() {
        return ingestSeq;
    }

    public String getTs() {
        return ts;
    }

    public String getCellId() {
        return cellId;
    }

    public String getDlBytesTotal() {
        return dlBytesTotal;
    }

    public String getPrbUtil() {
        return prbUtil;
    }

    public String getRrcConn() {
        return rrcConn;
    }

    public String getDropCalls() {
        return dropCalls;
    }

    public String getCallAttempts() {
        return callAttempts;
    }

    public String getAvailSec() {
        return availSec;
    }
}
