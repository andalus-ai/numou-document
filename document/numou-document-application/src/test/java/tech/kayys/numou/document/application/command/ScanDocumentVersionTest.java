package tech.kayys.numou.document.application.command;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ScanDocumentVersionTest {
    @Test
    void legacy_command_is_non_worker_scan() {
        var command = new ScanDocumentVersion("tenant", "document", "version");

        assertFalse(command.isLeasedJob());
        assertNull(command.scanJobId());
        assertNull(command.leaseToken());
    }

    @Test
    void worker_command_requires_and_carries_both_fencing_values() {
        var jobId = UUID.randomUUID();
        var leaseToken = UUID.randomUUID();

        var command = new ScanDocumentVersion("tenant", "document", "version", jobId, leaseToken);

        assertTrue(command.isLeasedJob());
        assertEquals(jobId, command.scanJobId());
        assertEquals(leaseToken, command.leaseToken());
    }

    @Test
    void worker_command_rejects_partial_fencing_identity() {
        assertThrows(IllegalArgumentException.class,
                () -> new ScanDocumentVersion("tenant", "document", "version", UUID.randomUUID(), null));
        assertThrows(IllegalArgumentException.class,
                () -> new ScanDocumentVersion("tenant", "document", "version", null, UUID.randomUUID()));
    }
}
