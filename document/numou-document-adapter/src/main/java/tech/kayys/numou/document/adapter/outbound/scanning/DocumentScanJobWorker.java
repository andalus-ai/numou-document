package tech.kayys.numou.document.adapter.outbound.scanning;

import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tech.kayys.numou.document.adapter.outbound.postgres.ClaimedDocumentScanJob;
import tech.kayys.numou.document.adapter.outbound.postgres.DocumentScanJobRepository;
import tech.kayys.numou.document.application.command.ScanDocumentVersion;
import tech.kayys.numou.document.application.command.ScanDocumentVersionHandler;
import tech.kayys.numou.accounting.domain.document.DocumentScanStatus;
import tech.kayys.numou.foundation.domain.time.DomainClock;

import java.time.Duration;

@ApplicationScoped
public class DocumentScanJobWorker {
    private static final Duration LEASE_DURATION = Duration.ofMinutes(30);
    private static final Duration SCAN_TIMEOUT = Duration.ofMinutes(20);

    private final DocumentScanJobRepository jobs;
    private final ScanDocumentVersionHandler scanner;
    private final DomainClock clock;
    private final int batchSize;
    private final int maximumAttempts;

    @Inject
    public DocumentScanJobWorker(
            DocumentScanJobRepository jobs,
            ScanDocumentVersionHandler scanner,
            DomainClock clock,
            @ConfigProperty(name = "numou.document.scan.batch-size", defaultValue = "10") int batchSize,
            @ConfigProperty(name = "numou.document.scan.max-attempts", defaultValue = "8") int maximumAttempts) {
        if (batchSize < 1 || batchSize > 100 || maximumAttempts < 1) {
            throw new IllegalArgumentException("Invalid document scan worker configuration");
        }
        this.jobs = jobs;
        this.scanner = scanner;
        this.clock = clock;
        this.batchSize = batchSize;
        this.maximumAttempts = maximumAttempts;
    }

    @Scheduled(every = "${numou.document.scan.poll-interval:15s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    Uni<Void> poll() {
        var now = clock.now();
        return jobs.claimPending(now, now.plus(LEASE_DURATION), batchSize)
                .chain(claimed -> Multi.createFrom().iterable(claimed)
                        .onItem().transformToUni(this::process)
                        .merge(4)
                        .collect().last()
                        .replaceWithVoid());
    }

    private Uni<Void> process(ClaimedDocumentScanJob job) {
        var command = new ScanDocumentVersion(
                job.tenantId(), job.documentId(), job.documentVersionId(), job.id(), job.leaseToken());
        return scanner.handle(command)
                .ifNoItem().after(SCAN_TIMEOUT).fail()
                .chain(result -> result.status() == DocumentScanStatus.FAILED
                        ? retry(job, result.failureCode())
                        : jobs.markCompleted(job.id(), job.leaseToken(), clock.now()).replaceWithVoid())
                .onFailure().recoverWithUni(failure -> retry(job, failure.getMessage()));
    }

    private Uni<Void> retry(ClaimedDocumentScanJob job, String error) {
        return jobs.scheduleRetry(
                job.id(),
                job.leaseToken(),
                clock.now().plus(retryDelay(job.attemptCount())),
                error,
                maximumAttempts
        ).replaceWithVoid();
    }

    static Duration retryDelay(int attempt) {
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive");
        }
        long seconds = 15;
        for (int i = 1; i < attempt && seconds < 3600; i++) {
            seconds = Math.min(3600, seconds * 3);
        }
        return Duration.ofSeconds(seconds);
    }
}
