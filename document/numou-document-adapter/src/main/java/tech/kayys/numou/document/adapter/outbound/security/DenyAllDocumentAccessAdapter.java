package tech.kayys.numou.document.adapter.outbound.security;

import io.quarkus.arc.DefaultBean;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import tech.kayys.numou.document.application.port.DocumentAccessPort;

/**
 * Secure default used when no authorization integration is installed.
 * Deployments should add the optional Identity bridge (or another trusted
 * DocumentAccessPort implementation) to enable access.
 */
@DefaultBean
@ApplicationScoped
public class DenyAllDocumentAccessAdapter implements DocumentAccessPort {
    @Override
    public Uni<Void> require(String tenantId, String permission) {
        return Uni.createFrom().failure(
                new SecurityException("Document access control is not configured")
        );
    }
}
