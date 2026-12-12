package tech.kayys.numou.document.adapter.outbound.postgres;

import java.util.UUID;

/** A scan job claimed by one worker lease. */
public record ClaimedDocumentScanJob(
        UUID id,
        String tenantId,
        String documentId,
        String documentVersionId,
        UUID leaseToken,
        int attemptCount
) { }
