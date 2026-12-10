package tech.kayys.numou.document.application.command;

/** Requests a short-lived download capability for one immutable document version. */
public record DownloadDocument(String tenantId, String documentId, String documentVersionId) {
    public DownloadDocument {
        if (tenantId == null || tenantId.isBlank()
                || documentId == null || documentId.isBlank()
                || documentVersionId == null || documentVersionId.isBlank()) {
            throw new IllegalArgumentException("tenantId, documentId and documentVersionId are required");
        }
    }
}
