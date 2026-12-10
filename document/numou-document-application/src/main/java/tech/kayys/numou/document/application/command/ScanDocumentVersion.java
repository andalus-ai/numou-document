package tech.kayys.numou.document.application.command;

import java.util.UUID;

/**
 * Scan one immutable version. Worker-originated commands carry both the job
 * identity and lease token so persistence can fence stale workers.
 */
public record ScanDocumentVersion(
        String tenantId,
        String documentId,
        String documentVersionId,
        UUID scanJobId,
        UUID leaseToken
) {
    public ScanDocumentVersion(String tenantId, String documentId, String documentVersionId) {
        this(tenantId, documentId, documentVersionId, null, null);
    }

    public ScanDocumentVersion {
        if (tenantId == null || tenantId.isBlank()
                || documentId == null || documentId.isBlank()
                || documentVersionId == null || documentVersionId.isBlank()) {
            throw new IllegalArgumentException("tenantId, documentId and documentVersionId are required");
        }
        if ((scanJobId == null) != (leaseToken == null)) {
            throw new IllegalArgumentException("scanJobId and leaseToken must be provided together");
        }
    }

    public boolean isLeasedJob() {
        return scanJobId != null;
    }
}
