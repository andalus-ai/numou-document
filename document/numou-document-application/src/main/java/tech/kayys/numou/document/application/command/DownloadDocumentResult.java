package tech.kayys.numou.document.application.command;

import java.time.Instant;
import java.util.Map;

/** Short-lived storage capability; never contains the underlying storage key. */
public record DownloadDocumentResult(String downloadUrl, Instant expiresAt, Map<String, String> requiredHeaders) {
    public DownloadDocumentResult {
        if (downloadUrl == null || downloadUrl.isBlank()) {
            throw new IllegalArgumentException("downloadUrl is required");
        }
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt is required");
        }
        requiredHeaders = requiredHeaders == null ? Map.of() : Map.copyOf(requiredHeaders);
    }
}
