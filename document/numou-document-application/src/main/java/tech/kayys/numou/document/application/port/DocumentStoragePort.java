package tech.kayys.numou.document.application.port;

import io.smallrye.mutiny.Uni;

import java.time.Instant;
import java.util.Map;

public interface DocumentStoragePort {
    Uni<UploadTarget> createUploadTarget(UploadTargetRequest request);

    /**
     * Creates a short-lived read capability for a server-resolved storage key.
     * The default fails closed until the configured provider implements downloads.
     */
    default Uni<DownloadTarget> createDownloadTarget(DownloadTargetRequest request) {
        return Uni.createFrom().failure(
                new UnsupportedOperationException("Trusted document downloads are not configured"));
    }

    Uni<StoredDocument> inspect(String storageKey);

    Uni<Void> delete(String storageKey);

    record UploadTarget(String storageKey, String uploadUrl, Instant expiresAt, Map<String, String> requiredHeaders) {
        public UploadTarget {
            requiredHeaders = requiredHeaders == null ? Map.of() : Map.copyOf(requiredHeaders);
        }

        public UploadTarget(String storageKey, String uploadUrl, Instant expiresAt) {
            this(storageKey, uploadUrl, expiresAt, Map.of());
        }
    }

    record DownloadTargetRequest(
            String tenantId,
            String documentId,
            String documentVersionId,
            String storageKey,
            Instant expiresAt
    ) { }

    record DownloadTarget(String downloadUrl, Instant expiresAt, Map<String, String> requiredHeaders) {
        public DownloadTarget {
            requiredHeaders = requiredHeaders == null ? Map.of() : Map.copyOf(requiredHeaders);
        }
    }

    record UploadTargetRequest(
            String tenantId,
            String uploadSessionId,
            String fileName,
            String contentType,
            long expectedSize,
            String expectedSha256,
            Instant expiresAt
    ) {}

    record StoredDocument(long size, String contentType, String sha256) {}
}
