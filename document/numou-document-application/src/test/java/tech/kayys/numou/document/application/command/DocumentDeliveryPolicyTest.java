package tech.kayys.numou.document.application.command;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.domain.document.*;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DocumentDeliveryPolicyTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final DocumentId DOCUMENT_ID = DocumentId.generate();
    private static final DocumentVersionId VERSION_ID = DocumentVersionId.generate();
    private static final Document DOCUMENT = Document.reconstitute(
            DOCUMENT_ID, DocumentType.GENERAL, DocumentClassification.INTERNAL, DocumentStatus.ACTIVE,
            DocumentMetadata.of("test.pdf", "application/pdf", 12), List.of(new DocumentVersion(VERSION_ID, 1, "a".repeat(64),
                    "tenant/document/version", NOW)));

    @Test
    void only_clean_result_for_exact_document_and_version_is_servable() {
        var clean = new DocumentScanResult(DOCUMENT_ID, VERSION_ID, DocumentScanStatus.CLEAN,
                "test-scanner", "sig-1", null, NOW);
        assertDoesNotThrow(() -> DocumentDeliveryPolicy.requireSafeToServe(DOCUMENT, VERSION_ID, clean));
    }

    @Test
    void infected_and_failed_results_are_rejected() {
        var infected = new DocumentScanResult(DOCUMENT_ID, VERSION_ID, DocumentScanStatus.INFECTED,
                "test-scanner", "sig-1", null, NOW);
        var failed = new DocumentScanResult(DOCUMENT_ID, VERSION_ID, DocumentScanStatus.FAILED,
                "test-scanner", "sig-1", "SCANNER_ERROR", NOW);
        assertThrows(IllegalStateException.class,
                () -> DocumentDeliveryPolicy.requireSafeToServe(DOCUMENT, VERSION_ID, infected));
        assertThrows(IllegalStateException.class,
                () -> DocumentDeliveryPolicy.requireSafeToServe(DOCUMENT, VERSION_ID, failed));
        assertThrows(IllegalStateException.class,
                () -> DocumentDeliveryPolicy.requireSafeToServe(DOCUMENT, VERSION_ID, null));
    }

    @Test
    void verdict_for_another_document_or_version_is_rejected() {
        var wrongDocument = new DocumentScanResult(DocumentId.generate(), VERSION_ID, DocumentScanStatus.CLEAN,
                "test-scanner", "sig-1", null, NOW);
        var wrongVersion = new DocumentScanResult(DOCUMENT_ID, DocumentVersionId.generate(),
                DocumentScanStatus.CLEAN, "test-scanner", "sig-1", null, NOW);
        assertThrows(IllegalStateException.class,
                () -> DocumentDeliveryPolicy.requireSafeToServe(DOCUMENT, VERSION_ID, wrongDocument));
        assertThrows(IllegalStateException.class,
                () -> DocumentDeliveryPolicy.requireSafeToServe(DOCUMENT, VERSION_ID, wrongVersion));
    }

    @Test
    void archived_and_deleted_documents_are_rejected() {
        var clean = new DocumentScanResult(DOCUMENT_ID, VERSION_ID, DocumentScanStatus.CLEAN,
                "test-scanner", "sig-1", null, NOW);
        var archived = Document.reconstitute(DOCUMENT_ID, DocumentType.GENERAL, DocumentClassification.INTERNAL,
                DocumentStatus.ARCHIVED, DocumentMetadata.of("test.pdf", "application/pdf", 12), DOCUMENT.versions());
        var deleted = Document.reconstitute(DOCUMENT_ID, DocumentType.GENERAL, DocumentClassification.INTERNAL,
                DocumentStatus.DELETED, DocumentMetadata.of("test.pdf", "application/pdf", 12), DOCUMENT.versions());
        assertThrows(IllegalStateException.class,
                () -> DocumentDeliveryPolicy.requireSafeToServe(archived, VERSION_ID, clean));
        assertThrows(IllegalStateException.class,
                () -> DocumentDeliveryPolicy.requireSafeToServe(deleted, VERSION_ID, clean));
    }
}
