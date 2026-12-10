package tech.kayys.numou.document.application.command;

import tech.kayys.numou.accounting.domain.document.Document;
import tech.kayys.numou.accounting.domain.document.DocumentScanResult;
import tech.kayys.numou.accounting.domain.document.DocumentStatus;
import tech.kayys.numou.accounting.domain.document.DocumentVersionId;

import java.util.Objects;

/** Central fail-closed policy for serving immutable document revisions. */
public final class DocumentDeliveryPolicy {
    private DocumentDeliveryPolicy() { }

    public static void requireSafeToServe(Document document, DocumentVersionId versionId,
                                          DocumentScanResult scanResult) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(versionId, "versionId");
        if (document.status() == DocumentStatus.DELETED || document.status() == DocumentStatus.ARCHIVED) {
            throw new IllegalStateException("Archived or deleted documents cannot be downloaded");
        }
        boolean versionExists = document.versions().stream().anyMatch(version -> version.id().equals(versionId));
        if (!versionExists) {
            throw new IllegalArgumentException("Document version was not found for this tenant and document");
        }
        if (scanResult == null
                || !scanResult.documentId().equals(document.id())
                || !scanResult.versionId().equals(versionId)
                || !scanResult.isSafeToServe()) {
            throw new IllegalStateException("Document version is not approved for delivery");
        }
    }
}
