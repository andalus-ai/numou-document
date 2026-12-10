package tech.kayys.numou.document.adapter.outbound.postgres;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@ApplicationScoped
public class PostgresDocumentScanJobRepository implements DocumentScanJobRepository {
    @Override
    public Uni<List<ClaimedDocumentScanJob>> claimPending(Instant now, Instant leaseUntil, int limit) {
        if (limit < 1 || limit > 100) {
            return Uni.createFrom().failure(new IllegalArgumentException("Scan batch size must be 1..100"));
        }
        if (leaseUntil == null || !leaseUntil.isAfter(now)) {
            return Uni.createFrom().failure(new IllegalArgumentException("Scan lease must expire after now"));
        }
        return Panache.withTransaction(() -> Panache.getSession()
                .chain(session -> session.createNativeQuery("""
                                SELECT id
                                FROM document_scan_jobs
                                WHERE next_attempt_at <= :now
                                  AND (status = 'PENDING'
                                       OR (status = 'PROCESSING' AND lease_until <= :now))
                                ORDER BY created_at, id
                                LIMIT :limit
                                FOR UPDATE SKIP LOCKED
                                """, UUID.class)
                        .setParameter("now", now)
                        .setParameter("limit", limit)
                        .getResultList())
                .chain(ids -> {
                    Uni<List<ClaimedDocumentScanJob>> claimed =
                            Uni.createFrom().item(new ArrayList<>());
                    for (UUID id : ids) {
                        claimed = claimed.chain(result -> DocumentScanJobEntity
                                .<DocumentScanJobEntity>findById(id, LockModeType.PESSIMISTIC_WRITE)
                                .onItem().ifNull().failWith(() ->
                                        new IllegalStateException("Claimed scan job disappeared: " + id))
                                .map(entity -> {
                                    var token = UUID.randomUUID();
                                    entity.status = "PROCESSING";
                                    entity.leaseUntil = leaseUntil;
                                    entity.leaseToken = token;
                                    entity.attemptCount++;
                                    result.add(new ClaimedDocumentScanJob(
                                            entity.id,
                                            entity.tenantId.toString(),
                                            entity.documentId.toString(),
                                            entity.documentVersionId.toString(),
                                            token,
                                            entity.attemptCount));
                                    return result;
                                }));
                    }
                    return claimed.map(List::copyOf);
                }));
    }

    @Override
    public Uni<Boolean> markCompleted(UUID id, UUID leaseToken, Instant completedAt) {
        return Panache.withTransaction(() -> DocumentScanJobEntity
                .<DocumentScanJobEntity>findById(id, LockModeType.PESSIMISTIC_WRITE)
                .map(entity -> {
                    if (!ownsLease(entity, leaseToken)) {
                        return false;
                    }
                    entity.status = "COMPLETED";
                    entity.completedAt = completedAt;
                    clearLease(entity);
                    entity.lastError = null;
                    return true;
                }));
    }

    @Override
    public Uni<Boolean> scheduleRetry(
            UUID id, UUID leaseToken, Instant nextAttemptAt, String error, int maximumAttempts) {
        if (maximumAttempts < 1) {
            return Uni.createFrom().failure(new IllegalArgumentException("maximumAttempts must be positive"));
        }
        return Panache.withTransaction(() -> DocumentScanJobEntity
                .<DocumentScanJobEntity>findById(id, LockModeType.PESSIMISTIC_WRITE)
                .map(entity -> {
                    if (!ownsLease(entity, leaseToken)) {
                        return false;
                    }
                    entity.lastError = truncate(error);
                    clearLease(entity);
                    if (entity.attemptCount >= maximumAttempts) {
                        entity.status = "DEAD";
                    } else {
                        entity.status = "PENDING";
                        entity.nextAttemptAt = nextAttemptAt;
                    }
                    return true;
                }));
    }

    private static boolean ownsLease(DocumentScanJobEntity entity, UUID token) {
        return entity != null && "PROCESSING".equals(entity.status)
                && token != null && token.equals(entity.leaseToken);
    }

    private static void clearLease(DocumentScanJobEntity entity) {
        entity.leaseUntil = null;
        entity.leaseToken = null;
    }

    private static String truncate(String error) {
        if (error == null || error.isBlank()) {
            return "Unspecified document scan failure";
        }
        var value = error.strip();
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }
}
