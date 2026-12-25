# Numou Document Agent Guidelines

## Ownership
- Document owns document identity, metadata, classification, lifecycle, immutable versions, upload sessions, scan decisions, and document-to-aggregate evidence links.
- Storage owns byte persistence through the storage SPI and provider adapters. Do not place provider SDKs in domain or application modules.
- Identity owns principals and authorization. Document may depend on Identity's published public adapter/port; never copy Identity internals or authorization rules.
- Finance and other capabilities consume stable Document identifiers and public contracts. They must not own document bytes or duplicate Document aggregates.

## Invariants
- Keep tenant ownership explicit in all persistence keys, repository methods, uniqueness constraints, and authorization checks.
- A document version is immutable and content-addressed by a verified SHA-256 digest.
- Scan decisions are version-scoped. Only CLEAN for the exact tenant/document/version authorizes delivery; PENDING, FAILED, and INFECTED fail closed.
- Upload completion must verify the stored object and digest; never trust client-supplied metadata as proof of content.
- Evidence links are immutable/versioned and retain actor attribution.
- Outbox records commit atomically with domain state. Delivery is at-least-once; consumers deduplicate by event ID.
- Production must not silently fall back to local filesystem storage.
- Storage inventory must be bounded, tenant/prefix scoped, and use opaque continuation tokens bound to the same request scope. Inventory is not authorization and is not a transactional snapshot.

## Dependencies and layering
- Domain depends only on Core/Foundation domain primitives and JDK types.
- Application depends on Document domain, Foundation application contracts, and ports.
- Adapters implement ports and may depend on Quarkus, persistence, messaging, and storage SDKs. Keep cross-capability integrations in optional bridge modules when their artifacts are independently released.
- The core Document adapter must not depend on the Identity adapter artifact. The optional `document-identity/` bridge may depend on the published Identity adapter and must delegate authorization to Identity's public `AuthorizationService` contract.
- When no access-control bridge is installed, the default Document access adapter must deny requests. Never use an allow-all fallback or embed local authorization policy.
- Cross-repository consumers use published public artifacts, never private packages or shared database tables.
- Do not introduce a second Money, tenant, identity, or authorization model.
- Keep the domain package capability-neutral. Package moves require a coordinated public API migration and consumer update.

## Quarkus platform policy
- The Quarkus adapter and optional Quarkus-dependent bridge must use the same pinned Quarkus platform BOM and Maven plugin version.
- Current platform baseline: Quarkus 4.0.2, with Java 21 as the minimum CI/runtime baseline.
- Upgrade Quarkus only through a coordinated platform BOM, Maven plugin, extension, and migration review; do not mix Quarkus 3 and 4 artifacts in one application.
- Quarkus 4 uses Vert.x 5 and Jackson 3. Review direct Vert.x/Mutiny SQL client calls, Jackson imports/configuration, and Hibernate Reactive/Panache changes when upgrading.
- Keep the stable domain and application modules free of Quarkus dependencies.

## Database migrations
- Every Flyway migration version must be unique within each application migration location. Never add a second file with an existing `V<n>` prefix.
- Once a migration version has shipped to an environment, do not rename or edit it; add a forward-only migration instead. Resolve duplicate versions before the first deployment by preserving the earlier migration and assigning the later change the next unused version.

## Verification
- Run the domain/application reactor and storage reactor commands in the root README.
- Run the Quarkus adapter reactor on JDK 21; the optional Identity bridge is verified separately when its published Identity adapter dependency is available.
- Add tests for tenant isolation, immutable versioning, scan-state transitions, idempotency, outbox retry, and storage failure modes.
- PostgreSQL adapter integration tests must run against a real PostgreSQL instance through Testcontainers; cover Flyway from an empty database, version-triggered scan enqueueing, tenant-scoped foreign keys, `FOR UPDATE SKIP LOCKED`, and lease-fenced verdict persistence. Keep these tests in the normal Maven `verify` lifecycle and do not silently skip them in CI.
- Never claim tests passed unless the relevant workflow completed successfully.

## Pull requests
Describe ownership, API/event/schema compatibility, tenant/security impact, migration behavior, tests, and unresolved external dependencies. Do not merge PRs or make destructive changes without explicit authorization.


## Architecture references
- Read [docs/ARCHITECTURE-OWNERSHIP.md](docs/ARCHITECTURE-OWNERSHIP.md) before changing ownership, dependencies, or public contracts.
- Follow [docs/IMPLEMENTATION-ROADMAP.md](docs/IMPLEMENTATION-ROADMAP.md) for phase sequencing and verification gates.
- Treat architecture documentation as intended policy, not proof that implementation or CI currently satisfies it; inspect source and tests before making claims.
