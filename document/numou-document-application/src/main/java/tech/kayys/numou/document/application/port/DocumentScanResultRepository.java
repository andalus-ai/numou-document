package tech.kayys.numou.document.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.document.DocumentId;
import tech.kayys.numou.accounting.domain.document.DocumentScanResult;
import tech.kayys.numou.accounting.domain.document.DocumentVersionId;

import java.util.Optional;
import java.util.UUID;

/**
 * Persists the authoritative verdict for an immutable document version.
 * Implementations must be tenant-scoped and reject replacement of CLEAN/INFECTED
 * terminal decisions. FAILED may be replaced by a later successful retry.
 */
public interface DocumentScanResultRepository {
    /**
     * @return true only when a new verdict was recorded; false for an idempotent
     *         replay or when a terminal decision already exists.
     */
    Uni<Boolean> record(String tenantId, DocumentScanResult result);

    /**
     * Reads the authoritative verdict for the exact tenant/document/version tuple.
     * The default deliberately fails closed until an adapter implements this query.
     */
    default Uni<Optional<DocumentScanResult>> findByVersion(
            String tenantId, DocumentId documentId, DocumentVersionId versionId) {
        return Uni.createFrom().failure(
                new UnsupportedOperationException("Trusted document scan-result lookup is not configured"));
    }

    /**
     * Persists a worker verdict only while the exact durable scan-job lease is
     * still owned by this worker. Production adapters must implement an atomic
     * lease fence; adapters without one fail closed.
     */
    default Uni<Boolean> record(
            String tenantId, DocumentScanResult result, UUID scanJobId, UUID leaseToken) {
        return Uni.createFrom().failure(
                new UnsupportedOperationException("Atomic scan-job lease fencing is not configured"));
    }
}
