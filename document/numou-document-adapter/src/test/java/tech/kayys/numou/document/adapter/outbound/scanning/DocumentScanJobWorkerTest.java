package tech.kayys.numou.document.adapter.outbound.scanning;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DocumentScanJobWorkerTest {
    @Test
    void retry_delay_is_exponential_and_capped() {
        assertEquals(Duration.ofSeconds(15), DocumentScanJobWorker.retryDelay(1));
        assertEquals(Duration.ofSeconds(45), DocumentScanJobWorker.retryDelay(2));
        assertEquals(Duration.ofSeconds(135), DocumentScanJobWorker.retryDelay(3));
        assertEquals(Duration.ofSeconds(405), DocumentScanJobWorker.retryDelay(4));
        assertEquals(Duration.ofSeconds(1215), DocumentScanJobWorker.retryDelay(5));
        assertEquals(Duration.ofSeconds(3600), DocumentScanJobWorker.retryDelay(7));
        assertEquals(Duration.ofSeconds(3600), DocumentScanJobWorker.retryDelay(50));
    }

    @Test
    void retry_delay_requires_a_positive_attempt_number() {
        assertThrows(IllegalArgumentException.class, () -> DocumentScanJobWorker.retryDelay(0));
    }
}
