package tech.kayys.numou.document.adapter.outbound.postgres;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import tech.kayys.numou.accounting.domain.document.DocumentScanResult;
import tech.kayys.numou.accounting.domain.document.DocumentScanStatus;
import tech.kayys.numou.accounting.domain.document.DocumentId;
import tech.kayys.numou.accounting.domain.document.DocumentVersionId;

import java.util.Optional;
import java.util.UUID;
import tech.kayys.numou.document.application.port.DocumentScanResultRepository;

@ApplicationScoped
public class PostgresDocumentScanResultRepository implements DocumentScanResultRepository {
    private static final String FENCED_RECORD_SQL = """
            WITH owned_job AS (
                SELECT id
                FROM document_scan_jobs
                WHERE id = :jobId
                  AND tenant_id = :tenantId
                  AND document_id = :documentId
                  AND document_version_id = :versionId
                  AND status = 'PROCESSING'
                  AND lease_token = :leaseToken
                FOR UPDATE
            )
            INSERT INTO document_version_scan_results (
                tenant_id, document_id, document_version_id, scan_status,
                scanner, signature_version, failure_code, scanned_at, updated_at
            )
            SELECT :tenantId, :documentId, :versionId, :status,
                   :scanner, :signatureVersion, :failureCode, :scannedAt, :scannedAt
            FROM owned_job
            ON CONFLICT (tenant_id, document_id, document_version_id)
            DO UPDATE SET
                scan_status = EXCLUDED.scan_status,
                scanner = EXCLUDED.scanner,
                signature_version = EXCLUDED.signature_version,
                failure_code = EXCLUDED.failure_code,
                scanned_at = EXCLUDED.scanned_at,
                updated_at = EXCLUDED.updated_at
            WHERE document_version_scan_results.scan_status NOT IN ('CLEAN', 'INFECTED')
              AND (
                  document_version_scan_results.scan_status = 'PENDING'
                  OR (
                      document_version_scan_results.scan_status = 'FAILED'
                      AND document_version_scan_results.scanned_at < EXCLUDED.scanned_at
                  )
              )
            """;

    @Override
    public Uni<Boolean> record(String tenantId, DocumentScanResult result) {
        var tenantUuid = PostgresDocumentRepository.parseUuid(tenantId, "tenantId");
        var documentUuid = PostgresDocumentRepository.parseUuid(result.documentId().value(), "documentId");
        var versionUuid = PostgresDocumentRepository.parseUuid(result.versionId().value(), "documentVersionId");
        var key = new DocumentScanResultKey(tenantUuid, documentUuid, versionUuid);

        return DocumentScanResultEntity.<DocumentScanResultEntity>findById(key)
                .chain(existing -> {
                    if (existing != null) {
                        if (!canReplace(existing, result)) {
                            return Uni.createFrom().item(false);
                        }
                        apply(existing, result);
                        return Uni.createFrom().item(true);
                    }

                    var created = new DocumentScanResultEntity();
                    created.tenantId = tenantUuid;
                    created.documentId = documentUuid;
                    created.documentVersionId = versionUuid;
                    apply(created, result);
                    return Panache.getSession()
                            .chain(session -> session.persist(created))
                            .replaceWith(true);
                });
    }

    /**
     * The job row is locked and its lease token checked in the same SQL statement
     * as the verdict write. A worker whose lease expired or was reclaimed cannot
     * persist CLEAN/INFECTED, even if its scanner call finishes late.
     */
    @Override
    public Uni<Boolean> record(
            String tenantId, DocumentScanResult result, UUID scanJobId, UUID leaseToken) {
        if (scanJobId == null || leaseToken == null) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("scanJobId and leaseToken are required"));
        }
        var tenantUuid = PostgresDocumentRepository.parseUuid(tenantId, "tenantId");
        var documentUuid = PostgresDocumentRepository.parseUuid(result.documentId().value(), "documentId");
        var versionUuid = PostgresDocumentRepository.parseUuid(result.versionId().value(), "documentVersionId");

        return Panache.getSession().chain(session -> session.createNativeQuery(FENCED_RECORD_SQL)
                .setParameter("jobId", scanJobId)
                .setParameter("tenantId", tenantUuid)
                .setParameter("documentId", documentUuid)
                .setParameter("versionId", versionUuid)
                .setParameter("leaseToken", leaseToken)
                .setParameter("status", result.status().name())
                .setParameter("scanner", result.scanner())
                .setParameter("signatureVersion", result.signatureVersion())
                .setParameter("failureCode", result.failureCode())
                .setParameter("scannedAt", result.scannedAt())
                .executeUpdate()
                .map(updated -> updated > 0));
    }

    @Override
    public Uni<Optional<DocumentScanResult>> findByVersion(
            String tenantId, DocumentId documentId, DocumentVersionId versionId) {
        var tenantUuid = PostgresDocumentRepository.parseUuid(tenantId, "tenantId");
        var documentUuid = PostgresDocumentRepository.parseUuid(documentId.value(), "documentId");
        var versionUuid = PostgresDocumentRepository.parseUuid(versionId.value(), "documentVersionId");
        return DocumentScanResultEntity.<DocumentScanResultEntity>find(
                        "tenantId = ?1 and documentId = ?2 and documentVersionId = ?3",
                        tenantUuid, documentUuid, versionUuid)
                .firstResult()
                .map(entity -> entity == null ? Optional.empty() : Optional.of(toDomain(entity)));
    }

    private static DocumentScanResult toDomain(DocumentScanResultEntity entity) {
        return new DocumentScanResult(
                DocumentId.of(entity.documentId.toString()),
                DocumentVersionId.of(entity.documentVersionId.toString()),
                DocumentScanStatus.valueOf(entity.scanStatus), entity.scanner,
                entity.signatureVersion, entity.failureCode, entity.scannedAt);
    }

    private static boolean canReplace(DocumentScanResultEntity existing, DocumentScanResult incoming) {
        var current = DocumentScanStatus.valueOf(existing.scanStatus);
        if (current == DocumentScanStatus.CLEAN || current == DocumentScanStatus.INFECTED) {
            return false;
        }
        if (current == DocumentScanStatus.PENDING) {
            return true;
        }
        // FAILED is retryable, but stale/equal worker results cannot overwrite newer evidence.
        return existing.scannedAt != null && incoming.scannedAt().isAfter(existing.scannedAt);
    }

    private static void apply(DocumentScanResultEntity target, DocumentScanResult result) {
        target.scanStatus = result.status().name();
        target.scanner = result.scanner();
        target.signatureVersion = result.signatureVersion();
        target.failureCode = result.failureCode();
        target.scannedAt = result.scannedAt();
        target.updatedAt = result.scannedAt();
    }
}
