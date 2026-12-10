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

## Dependencies and layering
- Domain depends only on Core/Foundation domain primitives and JDK types.
- Application depends on Document domain, Foundation application contracts, and ports.
- Adapters implement ports and may depend on Quarkus, persistence, messaging, storage SDKs, and published Identity contracts.
- Cross-repository consumers use published public artifacts, never private packages or shared database tables.
- Do not introduce a second Money, tenant, identity, or authorization model.
- Keep the domain package capability-neutral. Package moves require a coordinated public API migration and consumer update.

## Verification
- Run the domain/application reactor and storage reactor commands in the root README.
- Add tests for tenant isolation, immutable versioning, scan-state transitions, idempotency, outbox retry, and storage failure modes.
- Report adapter verification separately while the Identity artifact is unavailable.
- Never claim tests passed unless the relevant workflow completed successfully.

## Pull requests
Describe ownership, API/event/schema compatibility, tenant/security impact, migration behavior, tests, and unresolved external dependencies. Do not merge PRs or make destructive changes without explicit authorization.
