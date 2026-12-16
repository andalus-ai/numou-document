package tech.kayys.numou.documents.storage.local;

import tech.kayys.numou.documents.storage.spi.DocumentStorage;
import tech.kayys.numou.documents.storage.spi.StorageInventoryPage;
import tech.kayys.numou.documents.storage.spi.StorageInventoryRequest;
import tech.kayys.numou.documents.storage.spi.StorageKey;
import tech.kayys.numou.documents.storage.spi.StoredObjectMetadata;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.stream.Stream;

/**
 * Local filesystem adapter. The configured root is an application-owned
 * storage directory, not a user-controlled path. Symbolic links are rejected
 * on object paths to prevent escaping the storage root.
 */
public final class LocalFileDocumentStorage implements DocumentStorage {
    private final Path root;

    public LocalFileDocumentStorage(Path root) throws IOException {
        if (root == null) {
            throw new IllegalArgumentException("root is required");
        }
        Files.createDirectories(root);
        this.root = root.toRealPath();
        if (!Files.isDirectory(this.root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Configured storage root is not a directory");
        }
    }

    @Override
    public StoredObjectMetadata put(StorageKey key, InputStream content, long contentLength,
                                    String contentType, String expectedSha256) throws IOException {
        if (content == null) throw new IllegalArgumentException("content is required");
        if (contentLength < 0) throw new IllegalArgumentException("contentLength must be non-negative");
        Path target = resolve(key);
        Path parent = target.getParent();
        verifyNoSymlinkComponents(parent);
        Files.createDirectories(parent);
        verifyNoSymlinkComponents(parent);
        Path temp = Files.createTempFile(parent, ".numou-upload-", ".tmp");
        MessageDigest digest = sha256();
        long copied = 0;
        try {
            try (InputStream input = new DigestInputStream(content, digest)) {
                copied = Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            if (copied != contentLength) {
                throw new IOException("Uploaded content length did not match declared content length");
            }
            String actualSha = HexFormat.of().formatHex(digest.digest());
            if (expectedSha256 != null && !expectedSha256.isBlank()
                    && !actualSha.equalsIgnoreCase(expectedSha256.trim())) {
                throw new IOException("Uploaded content checksum did not match expected SHA-256");
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return metadata(key, target, contentLength, contentType, actualSha);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public Optional<StoredObject> get(StorageKey key) throws IOException {
        Path path = resolve(key);
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        verifyNoSymlinkComponents(path);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        StoredObjectMetadata metadata = metadata(key, path, Files.size(path), null, digest(path));
        InputStream input = Files.newInputStream(path, StandardOpenOption.READ);
        return Optional.of(new StoredObject() {
            @Override public StoredObjectMetadata metadata() { return metadata; }
            @Override public InputStream content() { return input; }
            @Override public void close() throws IOException { input.close(); }
        });
    }

    @Override
    public Optional<StoredObjectMetadata> head(StorageKey key) throws IOException {
        Path path = resolve(key);
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        verifyNoSymlinkComponents(path);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        return Optional.of(metadata(key, path, Files.size(path), null, digest(path)));
    }

    @Override
    public StorageInventoryPage inventory(StorageInventoryRequest request) throws IOException {
        if (request == null) throw new IllegalArgumentException("request is required");
        Path tenantRoot = root.resolve(request.tenantId()).normalize();
        if (!tenantRoot.startsWith(root) || tenantRoot.equals(root)) {
            throw new IOException("Tenant namespace resolves outside the configured storage root");
        }
        if (!Files.exists(tenantRoot, LinkOption.NOFOLLOW_LINKS)) {
            return new StorageInventoryPage(List.of(), null);
        }
        verifyNoSymlinkComponents(tenantRoot);
        if (!Files.isDirectory(tenantRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Tenant storage namespace is not a directory");
        }

        String after = decodeCursor(request, request.continuationToken());
        Comparator<Path> byObjectId = Comparator.comparing(path -> objectId(tenantRoot, path));
        PriorityQueue<Path> candidates = new PriorityQueue<>(request.pageSize() + 1, byObjectId.reversed());
        try (Stream<Path> paths = Files.walk(tenantRoot)) {
            var iterator = paths.iterator();
            while (iterator.hasNext()) {
                Path path = iterator.next();
                if (path.equals(tenantRoot) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                verifyNoSymlinkComponents(path);
                String id = objectId(tenantRoot, path);
                if (!id.startsWith(request.objectIdPrefix()) || (!after.isEmpty() && id.compareTo(after) <= 0)
                        || path.getFileName().toString().startsWith(".numou-upload-")) continue;
                candidates.add(path);
                if (candidates.size() > request.pageSize() + 1) candidates.poll();
            }
        }

        List<Path> ordered = new ArrayList<>(candidates);
        ordered.sort(byObjectId);
        boolean hasMore = ordered.size() > request.pageSize();
        List<StoredObjectMetadata> metadata = new ArrayList<>();
        int count = Math.min(request.pageSize(), ordered.size());
        for (int i = 0; i < count; i++) {
            Path path = ordered.get(i);
            StorageKey key = new StorageKey(request.tenantId(), objectId(tenantRoot, path));
            metadata.add(metadata(key, path, Files.size(path), null, digest(path)));
        }
        String next = hasMore && count > 0
                ? encodeCursor(request, objectId(tenantRoot, ordered.get(count - 1))) : null;
        return new StorageInventoryPage(metadata, next);
    }

    @Override
    public boolean delete(StorageKey key) throws IOException {
        Path path = resolve(key);
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return false;
        verifyNoSymlinkComponents(path);
        return Files.deleteIfExists(path);
    }

    private String objectId(Path tenantRoot, Path path) {
        return tenantRoot.relativize(path).toString().replace(path.getFileSystem().getSeparator(), "/");
    }

    private String encodePart(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private String decodePart(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private String decodeCursor(StorageInventoryRequest request, String token) throws IOException {
        if (token == null) return "";
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\.", -1);
            if (parts.length != 3 || !decodePart(parts[0]).equals(request.tenantId())
                    || !decodePart(parts[1]).equals(request.objectIdPrefix())) {
                throw new IOException("Inventory continuation token does not match this tenant namespace");
            }
            String cursor = decodePart(parts[2]);
            if (cursor.isEmpty()) throw new IOException("Inventory continuation token is empty");
            return cursor;
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid inventory continuation token", e);
        }
    }

    private String encodeCursor(StorageInventoryRequest request, String objectId) {
        return encodePart(request.tenantId()) + "." + encodePart(request.objectIdPrefix())
                + "." + encodePart(objectId);
    }

    private Path resolve(StorageKey key) throws IOException {
        if (key == null) throw new IllegalArgumentException("key is required");
        Path path = root.resolve(key.tenantId()).resolve(key.objectId()).normalize();
        if (!path.startsWith(root) || path.equals(root)) {
            throw new IOException("Storage key resolves outside the configured root");
        }
        return path;
    }

    private void verifyNoSymlinkComponents(Path path) throws IOException {
        Path current = root;
        Path relative = root.relativize(path.toAbsolutePath().normalize());
        for (Path part : relative) {
            current = current.resolve(part);
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(current)) {
                throw new IOException("Symbolic links are not allowed in document storage paths");
            }
        }
    }

    private StoredObjectMetadata metadata(StorageKey key, Path path, long length,
                                          String contentType, String sha) throws IOException {
        return new StoredObjectMetadata(key, length, contentType, sha,
                Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant(), null);
    }

    private String digest(Path path) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream input = new DigestInputStream(Files.newInputStream(path), digest)) {
            input.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM does not provide SHA-256", e);
        }
    }
}
