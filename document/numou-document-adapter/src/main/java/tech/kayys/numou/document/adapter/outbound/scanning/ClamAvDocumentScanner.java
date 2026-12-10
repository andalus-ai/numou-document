package tech.kayys.numou.document.adapter.outbound.scanning;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tech.kayys.numou.accounting.domain.document.DocumentScanStatus;
import tech.kayys.numou.documents.storage.spi.DocumentStorage;
import tech.kayys.numou.documents.storage.spi.StorageKey;
import tech.kayys.numou.document.application.port.DocumentScanner;
import tech.kayys.numou.foundation.domain.time.DomainClock;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

/**
 * ClamAV clamd INSTREAM adapter. Content is streamed from the configured
 * document store to clamd in bounded chunks; the complete object is never
 * buffered in memory. The actual digest is verified before a verdict is
 * returned to the application.
 */
@ApplicationScoped
public class ClamAvDocumentScanner implements DocumentScanner {
    private static final int CHUNK_SIZE = 64 * 1024;
    private static final int MAX_RESPONSE_BYTES = 4096;

    private final DocumentStorage storage;
    private final DomainClock clock;
    private final String host;
    private final int port;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;
    private final long maximumBytes;

    @Inject
    public ClamAvDocumentScanner(
            DocumentStorage storage,
            DomainClock clock,
            @ConfigProperty(name = "numou.document.scan.clamav.host", defaultValue = "localhost") String host,
            @ConfigProperty(name = "numou.document.scan.clamav.port", defaultValue = "3310") int port,
            @ConfigProperty(name = "numou.document.scan.clamav.connect-timeout", defaultValue = "3s") java.time.Duration connectTimeout,
            @ConfigProperty(name = "numou.document.scan.clamav.read-timeout", defaultValue = "5m") java.time.Duration readTimeout,
            @ConfigProperty(name = "numou.document.scan.clamav.max-bytes", defaultValue = "104857600") long maximumBytes) {
        if (host == null || host.isBlank() || port < 1 || port > 65535
                || connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero()
                || readTimeout == null || readTimeout.isNegative() || readTimeout.isZero()
                || maximumBytes < 1) {
            throw new IllegalArgumentException("Invalid ClamAV scanner configuration");
        }
        this.storage = storage;
        this.clock = clock;
        this.host = host.trim();
        this.port = port;
        this.connectTimeoutMillis = Math.toIntExact(Math.min(Integer.MAX_VALUE, connectTimeout.toMillis()));
        this.readTimeoutMillis = Math.toIntExact(Math.min(Integer.MAX_VALUE, readTimeout.toMillis()));
        this.maximumBytes = maximumBytes;
    }

    @Override
    public Uni<ScanVerdict> scan(ScanRequest request) {
        return Uni.createFrom().item(() -> scanBlocking(request))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private ScanVerdict scanBlocking(ScanRequest request) {
        Instant scannedAt = clock.now();
        try {
            StorageKey key = storageKey(request);
            Optional<DocumentStorage.StoredObject> stored = storage.get(key);
            if (stored.isEmpty()) {
                return failed("DOCUMENT_OBJECT_NOT_FOUND", scannedAt);
            }
            try (DocumentStorage.StoredObject object = stored.get();
                 Socket socket = new Socket()) {
                if (object.metadata().contentLength() > maximumBytes) {
                    return failed("DOCUMENT_EXCEEDS_SCAN_LIMIT", scannedAt);
                }
                socket.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
                socket.setSoTimeout(readTimeoutMillis);
                try (InputStream source = object.content();
                     DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                     DataInputStream input = new DataInputStream(socket.getInputStream())) {
                    output.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
                    MessageDigest digest = sha256();
                    byte[] buffer = new byte[CHUNK_SIZE];
                    long total = 0;
                    int read;
                    while ((read = source.read(buffer)) != -1) {
                        total += read;
                        if (total > maximumBytes) {
                            return failed("DOCUMENT_EXCEEDS_SCAN_LIMIT", scannedAt);
                        }
                        digest.update(buffer, 0, read);
                        output.writeInt(read);
                        output.write(buffer, 0, read);
                    }
                    output.writeInt(0);
                    output.flush();

                    String actualSha256 = HexFormat.of().formatHex(digest.digest());
                    if (!actualSha256.equalsIgnoreCase(request.sha256())) {
                        return failed("DOCUMENT_SHA256_MISMATCH", scannedAt);
                    }
                    if (object.metadata().sha256().isPresent()
                            && !actualSha256.equalsIgnoreCase(object.metadata().sha256().get())) {
                        return failed("STORAGE_SHA256_MISMATCH", scannedAt);
                    }
                    String response = readResponse(input);
                    if (response.endsWith(": OK")) {
                        return new ScanVerdict(Outcome.CLEAN, "clamav", null, null, scannedAt);
                    }
                    if (response.endsWith(" FOUND")) {
                        return new ScanVerdict(Outcome.INFECTED, "clamav", null, null, scannedAt);
                    }
                    return failed("CLAMAV_PROTOCOL_ERROR", scannedAt);
                }
            }
        } catch (IOException | IllegalArgumentException failure) {
            return failed("CLAMAV_UNAVAILABLE", scannedAt);
        }
    }

    private static StorageKey storageKey(ScanRequest request) {
        String objectId = request.storageKey();
        String tenantPrefix = request.tenantId() + "/";
        if (objectId.startsWith(tenantPrefix)) {
            objectId = objectId.substring(tenantPrefix.length());
        } else if (objectId.contains("/") && !objectId.startsWith(tenantPrefix)) {
            throw new IllegalArgumentException("Storage key tenant prefix does not match request");
        }
        return new StorageKey(request.tenantId(), objectId);
    }

    private static String readResponse(DataInputStream input) throws IOException {
        byte[] response = new byte[MAX_RESPONSE_BYTES];
        int length = 0;
        while (length < response.length) {
            int next = input.read();
            if (next == -1 || next == 0) break;
            response[length++] = (byte) next;
        }
        if (length == response.length) {
            throw new IOException("ClamAV response exceeded configured protocol limit");
        }
        return new String(response, 0, length, StandardCharsets.US_ASCII).trim();
    }

    private ScanVerdict failed(String code, Instant scannedAt) {
        return new ScanVerdict(Outcome.FAILED, "clamav", null, code, scannedAt);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("JVM does not provide SHA-256", impossible);
        }
    }
}
