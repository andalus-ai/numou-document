# Numou Document Implementation Roadmap

**Baseline:** Architecture ownership audit  
**Runtime:** Java 21+, Quarkus 4.0.2 for Quarkus adapters  
**Policy:** Incremental, backward-compatible hardening; no speculative rewrites.

## Delivery sequence

### M01 — Architecture and implementation audit
- Record repository/module ownership and dependency rules.
- Inventory Maven reactors, public contracts, migrations, event schemas and tests.
- Identify duplicated abstractions and cross-capability coupling.
- Establish a verified/gap/unknown status for each invariant.
- No production behavior changes in this phase.

**Exit criteria:** Source-backed inventory and prioritized, evidence-linked findings.

### M02 — Core lifecycle and concurrency hardening
- Model lifecycle transitions explicitly and validate allowed transitions.
- Keep lifecycle, scan state and processing state independent.
- Add optimistic concurrency/version checks where concurrent updates are possible.
- Preserve immutable version semantics and tenant-scoped lookups.
- Add transition audit/provenance tests.

**Exit criteria:** Transition matrix, concurrency tests, tenant-isolation tests and documented compatibility behavior.

### M03 — Upload and content-integrity reliability
- Verify upload completion idempotency and stored-object integrity.
- Verify SHA-256 on the server/provider boundary.
- Add bounded resumable/multipart behavior only where the current storage SPI supports it.
- Expire and clean abandoned sessions safely.
- Ensure failures cannot create trusted/available content.

**Exit criteria:** Retry, duplicate completion, partial upload, mismatch and storage-failure tests.

### M04 — Scan and trusted-delivery hardening
- Preserve exact tenant/document/version binding for verdicts.
- Verify lease fencing and stale-worker rejection.
- Verify download path fails closed for every non-CLEAN state.
- Keep signed URLs short-lived and provider-enforced.
- Test archived/deleted access denial.

**Exit criteria:** PostgreSQL integration coverage for concurrent claims, lease expiry and verdict fencing.

### M05 — Processing orchestration contracts
- Define provider-neutral job/request/result contracts.
- Make processing asynchronous, idempotent and recoverable.
- Keep OCR, preview, conversion and AI engines optional adapters.
- Prevent untrusted extracted text from becoming authorization or policy input.

**Exit criteria:** Contract tests, retry/dead-letter policy and worker recovery tests.

### M06 — Metadata and relationship evolution
- Define schema-versioned custom metadata without hardcoding consumer domains.
- Add validated classification vocabularies.
- Expand version-specific evidence relationships only where required by real consumers.
- Preserve actor attribution and tenant boundaries.

**Exit criteria:** Compatibility tests and consumer-neutral domain model.

### M07 — Retention and governance
- Define retention policy ports and legal-hold checks.
- Separate archival, soft deletion and physical destruction.
- Make destructive cleanup auditable and retry-safe.
- Respect legal holds and retention exceptions.

**Exit criteria:** Policy tests proving held/retained content cannot be destroyed.

### M08 — Search and discovery
- Define provider-neutral query contracts and tenant/permission-aware result filtering.
- Start with the existing relational database where appropriate.
- Keep external search engines optional.
- Treat indexing as eventually consistent and rebuildable.

**Exit criteria:** Tenant isolation, pagination, filter and stale-index tests.

### M09 — Operations and integration
- Standardize versioned event envelopes and consumer idempotency guidance.
- Add outbox lag, processing, storage and reconciliation metrics.
- Add bounded reconciliation for orphan objects and stuck jobs.
- Document operational recovery and data-residency configuration.

**Exit criteria:** Operational runbook and observable failure/recovery tests.

### M10 — Client and optional ecosystem integrations
- Publish stable client/API contracts.
- Add optional OCR, preview, search, signature and offline integrations only when independently justified.
- Integrate AI through Numou AI/Andalus contracts rather than embedding an AI runtime.
- Validate Alhambra consumption without sharing persistence internals.

**Exit criteria:** Consumer contract tests and independently buildable optional integrations.

## Required verification for every phase

- Run the domain/application Maven verification.
- Run storage SPI/provider verification.
- Run the Quarkus adapter verification with PostgreSQL Testcontainers and Docker.
- Verify the optional Identity bridge separately when its published dependency is available.
- Add tenant isolation, idempotency, immutability, failure-mode and compatibility tests relevant to the change.
- Report actual command results; never mark unexecuted tests as passing.

## Out of scope until evidence justifies them

- Replacing the existing document domain or storage SPI.
- Creating one Maven module per feature by default.
- Moving invoice, contract, drawing or identity-document business workflows into Document.
- Making OCR, AI, Elasticsearch/OpenSearch, a signature vendor or a cloud object store mandatory.
- Changing shipped Flyway migrations.
- Merging changes without explicit authorization.
