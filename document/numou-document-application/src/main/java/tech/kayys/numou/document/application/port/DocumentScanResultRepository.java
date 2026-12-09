package tech.kayys.numou.document.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.document.DocumentScanResult;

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
     * Persists a worker verdict only while the exact durable scan-job lease is
     * still owned by this worker. Adapters should lock/check the job row in the
     * same transaction as the result write.
     *
     * The default preserves compatibility for non-worker callers and test
     * doubles; production adapters must override this method with an atomic fence.
     */
    default Uni<Boolean> record(
            String tenantId, DocumentScanResult result, UUID scanJobId, UUID leaseToken) {
        if (scanJobId == null || leaseToken == null) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("scanJobId and leaseToken are required"));
        }
        return record(tenantId, result);
    }
}
