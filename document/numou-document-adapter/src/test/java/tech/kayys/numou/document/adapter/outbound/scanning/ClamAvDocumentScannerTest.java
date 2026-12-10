package tech.kayys.numou.document.adapter.outbound.scanning;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.document.application.port.DocumentScanner;
import tech.kayys.numou.documents.storage.spi.DocumentStorage;
import tech.kayys.numou.documents.storage.spi.StorageKey;
import tech.kayys.numou.documents.storage.spi.StoredObjectMetadata;
import tech.kayys.numou.foundation.domain.time.DomainClock;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClamAvDocumentScannerTest {
    @Test
    void clean_response_is_returned_only_after_digest_matches() throws Exception {
        byte[] content = "document payload".getBytes(StandardCharsets.UTF_8);
        String digest = sha256(content);
        try (ServerSocket server = clamd("stream: OK", true)) {
            var scanner = scanner(storage(content, digest, content.length), server.getLocalPort());
            var verdict = scanner.scan(request(digest)).await().atMost(Duration.ofSeconds(5));
            assertEquals(DocumentScanner.Outcome.CLEAN, verdict.outcome());
        }
    }

    @Test
    void digest_mismatch_fails_closed_even_when_clamd_says_clean() throws Exception {
        byte[] content = "tampered document".getBytes(StandardCharsets.UTF_8);
        try (ServerSocket server = clamd("stream: OK", true)) {
            var scanner = scanner(storage(content, sha256(content), content.length), server.getLocalPort());
            var verdict = scanner.scan(request("0".repeat(64))).await().atMost(Duration.ofSeconds(5));
            assertEquals(DocumentScanner.Outcome.FAILED, verdict.outcome());
            assertEquals("DOCUMENT_SHA256_MISMATCH", verdict.failureCode());
        }
    }

    @Test
    void found_response_is_infected() throws Exception {
        byte[] content = "eicar-like test fixture".getBytes(StandardCharsets.UTF_8);
        String digest = sha256(content);
        try (ServerSocket server = clamd("stream: Test-Signature FOUND", true)) {
            var scanner = scanner(storage(content, digest, content.length), server.getLocalPort());
            var verdict = scanner.scan(request(digest)).await().atMost(Duration.ofSeconds(5));
            assertEquals(DocumentScanner.Outcome.INFECTED, verdict.outcome());
        }
    }

    @Test
    void unterminated_clean_response_fails_closed() throws Exception {
        byte[] content = "document payload".getBytes(StandardCharsets.UTF_8);
        String digest = sha256(content);
        try (ServerSocket server = clamd("stream: OK", false)) {
            var scanner = scanner(storage(content, digest, content.length), server.getLocalPort());
            var verdict = scanner.scan(request(digest)).await().atMost(Duration.ofSeconds(5));
            assertEquals(DocumentScanner.Outcome.FAILED, verdict.outcome());
            assertEquals("CLAMAV_PROTOCOL_ERROR", verdict.failureCode());
        }
    }

    @Test
    void unexpected_response_prefix_cannot_be_accepted_as_clean() throws Exception {
        byte[] content = "document payload".getBytes(StandardCharsets.UTF_8);
        String digest = sha256(content);
        try (ServerSocket server = clamd("unexpected: OK", true)) {
            var scanner = scanner(storage(content, digest, content.length), server.getLocalPort());
            var verdict = scanner.scan(request(digest)).await().atMost(Duration.ofSeconds(5));
            assertEquals(DocumentScanner.Outcome.FAILED, verdict.outcome());
            assertEquals("CLAMAV_PROTOCOL_ERROR", verdict.failureCode());
        }
    }

    @Test
    void storage_length_mismatch_fails_closed() throws Exception {
        byte[] content = "document payload".getBytes(StandardCharsets.UTF_8);
        String digest = sha256(content);
        try (ServerSocket server = clamd("stream: OK", true)) {
            var scanner = scanner(storage(content, digest, content.length + 1L), server.getLocalPort());
            var verdict = scanner.scan(request(digest)).await().atMost(Duration.ofSeconds(5));
            assertEquals(DocumentScanner.Outcome.FAILED, verdict.outcome());
            assertEquals("STORAGE_SIZE_MISMATCH", verdict.failureCode());
        }
    }

    private static ClamAvDocumentScanner scanner(DocumentStorage storage, int port) {
        DomainClock clock = () -> Instant.parse("2026-01-01T00:00:00Z");
        return new ClamAvDocumentScanner(storage, clock, "127.0.0.1", port,
                Duration.ofSeconds(1), Duration.ofSeconds(2), 1024 * 1024);
    }

    private static DocumentScanner.ScanRequest request(String digest) {
        return new DocumentScanner.ScanRequest("tenant-1", "document-1", "version-1",
                "objects/document-1/version-1", digest);
    }

    private static DocumentStorage storage(byte[] bytes, String storedDigest, long declaredSize) {
        return new DocumentStorage() {
            private final StorageKey key = new StorageKey("tenant-1", "objects/document-1/version-1");

            @Override
            public StoredObjectMetadata put(StorageKey key, java.io.InputStream content, long length,
                                            String contentType, String sha256) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<StoredObject> get(StorageKey requested) {
                if (!key.tenantId().equals(requested.tenantId()) || !key.objectId().equals(requested.objectId())) {
                    return Optional.empty();
                }
                var metadata = new StoredObjectMetadata(key, declaredSize, "application/octet-stream",
                        storedDigest, Instant.EPOCH, null);
                return Optional.of(new StoredObject() {
                    @Override public StoredObjectMetadata metadata() { return metadata; }
                    @Override public java.io.InputStream content() { return new ByteArrayInputStream(bytes); }
                    @Override public void close() { }
                });
            }

            @Override public Optional<StoredObjectMetadata> head(StorageKey key) { return Optional.empty(); }
            @Override public boolean delete(StorageKey key) { return false; }
        };
    }

    private static ServerSocket clamd(String response, boolean terminate) throws IOException {
        ServerSocket server = new ServerSocket(0);
        Thread thread = new Thread(() -> {
            try (Socket socket = server.accept();
                 DataInputStream input = new DataInputStream(socket.getInputStream());
                 DataOutputStream output = new DataOutputStream(socket.getOutputStream())) {
                readZeroTerminated(input);
                while (true) {
                    int length = input.readInt();
                    if (length == 0) break;
                    input.skipNBytes(length);
                }
                String wireResponse = terminate ? response + "\\0" : response;
                output.write(wireResponse.getBytes(StandardCharsets.US_ASCII));
                output.flush();
            } catch (IOException ignored) {
                // The scanner closes the socket when the test finishes.
            }
        }, "clamd-test-server");
        thread.setDaemon(true);
        thread.start();
        return server;
    }

    private static void readZeroTerminated(DataInputStream input) throws IOException {
        while (input.readByte() != 0) {
            // Consume the clamd command.
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
