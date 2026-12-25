# Document Foundation Architecture and Ownership Audit

**Status:** Baseline architecture decision record  
**Scope:** Repository-level ownership and dependency boundaries  
**Runtime baseline:** Java 21+, Quarkus 4.0.2 for Quarkus adapters

## 1. Purpose

Numou Document is the domain-neutral document management foundation for Numou capabilities and Alhambra applications. It owns document identity and lifecycle, metadata, classification, immutable content versions, upload sessions, version-scoped scan decisions, and document-to-aggregate evidence links.

It does not own business records represented by documents, binary persistence implementations, identity principals, or authorization policy.

## 2. Existing repository boundaries

The repository currently documents these independently meaningful areas:

| Area | Responsibility | Boundary |
|---|---|---|
| `document/` | Document domain, application use cases, Quarkus/PostgreSQL/Kafka adapter | Core capability |
| `documents/` | Provider-neutral storage SPI, local and S3-compatible providers, configuration | Binary storage |
| `document-identity/` | Optional bridge to Numou Identity authorization | Optional integration |

The Document adapter and storage providers are independently versioned Maven reactors. The optional Identity bridge is separately built because it consumes a separately published Identity adapter contract.

This audit preserves these boundaries. It does not propose a package move or a new mandatory module.

## 3. Ownership matrix

| Concern | Owner | Explicitly not owned by |
|---|---|---|
| Document ID, metadata, classification and lifecycle | Document | Finance, Project, Construction, Identity |
| Immutable content versions and digest identity | Document | Storage provider |
| Upload session and completion orchestration | Document application | Consumer modules |
| Binary bytes, object keys and provider operations | Storage SPI/provider | Document domain |
| Malware scanning integration and version-scoped verdict | Document security workflow + scanner adapter | Consumer modules |
| Principals, tenant identity and authorization decisions | Numou Identity / trusted security context | Document |
| Invoice, contract, drawing, ID-card business meaning | Owning business capability | Document |
| Search engine implementation | Optional search adapter | Document domain |
| OCR, preview, conversion and AI extraction engines | Optional processing providers | Document domain |

Consumer capabilities may store stable Document identifiers and typed business relationships. They must not duplicate the Document aggregate or persist document bytes in their own domain tables.

## 4. Non-negotiable invariants

1. Tenant ownership is explicit in repository operations, persistence keys, uniqueness constraints and authorization.
2. A document version is immutable and uses a verified SHA-256 digest.
3. Scan decisions are scoped to the exact tenant, document and version. Only a trusted CLEAN verdict permits delivery.
4. PENDING, FAILED, INFECTED, missing and mismatched scan results fail closed.
5. Upload completion verifies the stored object and digest; client metadata is not proof of content.
6. Evidence links are immutable/versioned and retain actor attribution.
7. Outbox records commit atomically with domain state; delivery is at-least-once and consumers deduplicate by event ID.
8. Production never silently falls back to local filesystem storage.
9. Storage inventory is bounded and scoped; inventory is not authorization or a transactional snapshot.
10. Identity authorization is delegated through its published contract. Without the optional bridge, access is denied.
11. Raw storage keys, credentials and document bytes are not exposed in public APIs or general domain events.
12. Archived and deleted documents are not downloadable; download capabilities are short-lived.

## 5. Dependency rules

- Domain depends only on JDK and Numou Core/Foundation domain primitives.
- Application depends on Document domain, Foundation application contracts and ports.
- Adapters may depend on Quarkus, persistence, messaging and provider SDKs.
- Provider SDKs must not leak into domain or application modules.
- The core Document adapter must not depend on the Identity adapter artifact.
- Optional bridges depend only on published public contracts of the capability they integrate.
- Cross-capability communication uses versioned public APIs/events, never private packages or shared database tables.
- Do not introduce a second tenant, identity, authorization or Money model.

## 6. Capability extension policy

The following are candidates for optional capabilities, not immediate module-creation instructions:

- Processing orchestration and job adapters
- OCR and text extraction
- Preview and rendition generation
- Search providers
- Retention and legal-hold policy adapters
- Classification/AI enrichment
- Digital-signature and timestamp providers
- Offline synchronization clients

Create a separate module only when it has a stable contract, independent responsibility, meaningful optionality and a testable release boundary. Keep orchestration and policy contracts small; keep vendor engines in adapters.

## 7. Audit findings and verification status

The README and AGENTS.md establish the three repository areas and their stated invariants. This document records that intended architecture. It is **not** a claim that every implementation detail has been independently inspected or that all tests pass.

Before changing production code, inspect the actual Maven reactors, package dependencies, migrations, repository methods, REST contracts, event schemas, tests and CI workflows. Record each finding as:
- **Verified:** supported by source and tests.
- **Gap:** missing or contradicted by source/tests.
- **Unknown:** source or runtime evidence not yet inspected.

Do not infer implementation completeness from README claims.

## 8. Change control

- Preserve existing public APIs and database migration history.
- Never edit or rename a migration that may have shipped; add forward-only migrations.
- Resolve migration version collisions before deployment.
- Avoid broad package moves and speculative module proliferation.
- Keep changes small, reviewable and independently verifiable.
- Do not merge changes or make destructive changes without explicit authorization.
