package tech.kayys.numou.document.adapter.outbound.storage;

import io.quarkus.runtime.LaunchMode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import tech.kayys.numou.documents.storage.config.DocumentStorageProviderFactory;
import tech.kayys.numou.documents.storage.config.DocumentStorageSettings;
import tech.kayys.numou.documents.storage.config.StorageMode;
import tech.kayys.numou.documents.storage.spi.DocumentStorage;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;

/** Wires the repository's configured storage SPI into the document adapter. */
@ApplicationScoped
public class DocumentStorageProducer {
    @Produces
    @ApplicationScoped
    DocumentStorage documentStorage() throws IOException {
        Config config = ConfigProvider.getConfig();
        String configuredMode = config.getOptionalValue("numou.document.storage", String.class)
                .orElse("local").trim().toLowerCase(Locale.ROOT);
        StorageMode mode = switch (configuredMode) {
            case "local" -> StorageMode.LOCAL;
            case "s3", "cloud" -> StorageMode.CLOUD;
            case "rustfs", "external" -> StorageMode.EXTERNAL;
            default -> throw new IllegalStateException("Unsupported document storage mode: " + configuredMode);
        };
        if (LaunchMode.current() == LaunchMode.NORMAL && mode == StorageMode.LOCAL) {
            throw new IllegalStateException("Production document storage must use S3 or RustFS; local storage is disabled");
        }
        URI endpoint = config.getOptionalValue("numou.document.s3.endpoint", URI.class).orElse(null);
        DocumentStorageSettings settings = new DocumentStorageSettings(
                mode,
                mode == StorageMode.LOCAL ? "local" : (mode == StorageMode.EXTERNAL ? "rustfs" : "s3"),
                Path.of(config.getOptionalValue("numou.document.local-root", String.class)
                        .orElse(System.getProperty("java.io.tmpdir") + "/numou-documents")),
                endpoint,
                config.getOptionalValue("numou.document.s3.region", String.class).orElse("us-east-1"),
                config.getOptionalValue("numou.document.s3.bucket", String.class).orElse(null),
                config.getOptionalValue("numou.document.s3.path-style", Boolean.class).orElse(mode == StorageMode.EXTERNAL),
                config.getOptionalValue("numou.document.s3.access-key", String.class).orElse(null),
                config.getOptionalValue("numou.document.s3.secret-key", String.class).orElse(null),
                LaunchMode.current() == LaunchMode.NORMAL);
        return DocumentStorageProviderFactory.create(settings);
    }
}
