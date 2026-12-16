package tech.kayys.numou.documents.storage.spi;

import java.util.Objects;

/**
 * Bounded inventory request for one tenant namespace. Continuation tokens are
 * opaque and must only be reused with the same tenant and prefix.
 */
public record StorageInventoryRequest(
        String tenantId,
        String objectIdPrefix,
        int pageSize,
        String continuationToken) {

    public StorageInventoryRequest {
        // Reuse the canonical tenant validation without accepting an object key.
        new StorageKey(tenantId, "_inventory_validation");
        objectIdPrefix = objectIdPrefix == null ? "" : objectIdPrefix;
        if (objectIdPrefix.startsWith("/") || objectIdPrefix.startsWith("\\")
                || objectIdPrefix.indexOf('\\') >= 0 || objectIdPrefix.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid object identifier prefix");
        }
        for (String segment : objectIdPrefix.split("/", -1)) {
            if (".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("Object identifier prefix contains an unsafe path segment");
            }
        }
        if (pageSize < 1 || pageSize > 1000) {
            throw new IllegalArgumentException("pageSize must be between 1 and 1000");
        }
        if (continuationToken != null && continuationToken.isBlank()) {
            continuationToken = null;
        }
    }
}
