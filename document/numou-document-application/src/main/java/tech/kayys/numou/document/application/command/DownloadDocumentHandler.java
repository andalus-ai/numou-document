package tech.kayys.numou.document.application.command;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.document.DocumentId;
import tech.kayys.numou.accounting.domain.document.DocumentVersionId;
import tech.kayys.numou.document.application.port.DocumentAccessPort;
import tech.kayys.numou.document.application.port.DocumentRepository;
import tech.kayys.numou.document.application.port.DocumentScanResultRepository;
import tech.kayys.numou.document.application.port.DocumentStoragePort;
import tech.kayys.numou.foundation.domain.time.DomainClock;

import java.time.Duration;
import java.util.Objects;

/** Issues a short-lived download URL only after tenant authorization and exact-version scan approval. */
public final class DownloadDocumentHandler {
    private static final Duration DOWNLOAD_TTL = Duration.ofMinutes(5);

    private final DocumentAccessPort access;
    private final DocumentRepository documents;
    private final DocumentScanResultRepository scans;
    private final DocumentStoragePort storage;
    private final DomainClock clock;

    public DownloadDocumentHandler(DocumentAccessPort access, DocumentRepository documents,
                                   DocumentScanResultRepository scans, DocumentStoragePort storage,
                                   DomainClock clock) {
        this.access = Objects.requireNonNull(access);
        this.documents = Objects.requireNonNull(documents);
        this.scans = Objects.requireNonNull(scans);
        this.storage = Objects.requireNonNull(storage);
        this.clock = Objects.requireNonNull(clock);
    }

    public Uni<DownloadDocumentResult> handle(DownloadDocument command) {
        Objects.requireNonNull(command, "command");
        var documentId = DocumentId.of(command.documentId());
        var versionId = DocumentVersionId.of(command.documentVersionId());
        return access.require(command.tenantId(), "document:download")
                .chain(() -> documents.findById(command.tenantId(), documentId))
                .chain(found -> {
                    if (found.isEmpty()) {
                        return Uni.createFrom().failure(
                                new IllegalArgumentException("Document was not found for this tenant"));
                    }
                    var document = found.get();
                    var version = document.versions().stream()
                            .filter(candidate -> candidate.id().equals(versionId))
                            .findFirst()
                            .orElse(null);
                    if (version == null) {
                        return Uni.createFrom().failure(new IllegalArgumentException(
                                "Document version was not found for this tenant and document"));
                    }
                    return scans.findByVersion(command.tenantId(), documentId, versionId)
                            .chain(scan -> {
                                DocumentDeliveryPolicy.requireSafeToServe(document, versionId, scan.orElse(null));
                                var expiresAt = clock.now().plus(DOWNLOAD_TTL);
                                return storage.createDownloadTarget(new DocumentStoragePort.DownloadTargetRequest(
                                                command.tenantId(), command.documentId(), command.documentVersionId(),
                                                version.storageKey(), expiresAt))
                                        .map(target -> new DownloadDocumentResult(
                                                target.downloadUrl(), target.expiresAt(), target.requiredHeaders()));
                            });
                });
    }
}
