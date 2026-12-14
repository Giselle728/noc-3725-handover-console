package com.noc.handover.model;

import java.time.OffsetDateTime;

/**
 * Typed KPI staging row parsed by a worker thread prior to H2 batch insertion.
 * Numeric fields preserve blank CSV values as null (mapped to SQL NULL).
 */
public record KpiStagingRow(
        long ingestSeq,
        OffsetDateTime ts,
        String cellId,
        Long dlBytesTotal,
        Double prbUtil,
        Integer rrcConn,
        Integer dropCalls,
        Integer callAttempts,
        Integer availSec
) {
}
