package tech.kayys.numou.document.adapter.bootstrap;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import tech.kayys.numou.foundation.domain.time.DomainClock;

import java.time.Instant;

/**
 * Infrastructure default for hosts that do not provide their own clock.
 * Applications can replace this bean with a tenant/test-aware DomainClock.
 */
@ApplicationScoped
public class DocumentClockProducer {

    @Produces
    @ApplicationScoped
    @DefaultBean
    DomainClock systemDomainClock() {
        return Instant::now;
    }
}
