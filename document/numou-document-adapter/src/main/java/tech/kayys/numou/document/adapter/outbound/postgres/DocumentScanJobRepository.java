package tech.kayys.numou.document.adapter.outbound.postgres;

import io.smallrye.mutiny.Uni;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DocumentScanJobRepository {
    Uni<List<ClaimedDocumentScanJob>> claimPending(Instant now, Instant leaseUntil, int limit);

    /** Completes only when the caller still owns the lease token. */
    Uni<Boolean> markCompleted(UUID id, UUID leaseToken, Instant completedAt);

    /** Retries or dead-letters only when the caller still owns the lease token. */
    Uni<Boolean> scheduleRetry(
            UUID id, UUID leaseToken, Instant nextAttemptAt, String error, int maximumAttempts);
}
