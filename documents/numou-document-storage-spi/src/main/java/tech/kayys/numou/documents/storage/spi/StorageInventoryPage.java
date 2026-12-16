package tech.kayys.numou.documents.storage.spi;

import java.util.List;

/** One bounded page of tenant-owned objects from a provider inventory. */
public record StorageInventoryPage(
        List<StoredObjectMetadata> objects,
        String nextContinuationToken) {

    public StorageInventoryPage {
        objects = List.copyOf(objects == null ? List.of() : objects);
        if (nextContinuationToken != null && nextContinuationToken.isBlank()) {
            nextContinuationToken = null;
        }
    }

    public boolean hasMore() {
        return nextContinuationToken != null;
    }
}
