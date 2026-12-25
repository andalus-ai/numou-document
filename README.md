# Numou Document

Numou Document is the reusable document capability. It owns document identity, metadata, classification, immutable versions, lifecycle, evidence links, upload sessions, and version-scoped scan state. Binary storage is delegated to the separate storage SPI and provider adapters.

## Repository layout

- `document/`: domain, application use cases, and Quarkus/PostgreSQL/Kafka adapter.
- `documents/`: provider-neutral storage SPI, local and S3-compatible providers, and storage configuration.
- `document-identity/`: optional bridge to the separately released Numou Identity authorization adapter.

The Document adapter and storage providers are independently versioned Maven reactors. Identity authorization is integrated through the optional bridge, so the core Document adapter does not require the Identity adapter artifact to compile. The bridge depends on the published `numou-identity-adapter` contract and is built only by deployments that enable the Numou Identity integration.

## Build prerequisites

The repository consumes the shared `numou-parent`, `numou-framework`, and Foundation artifacts from [Numou Core](https://github.com/andalus-ai/numu). CI checks out a pinned Core revision and installs only the required parent/framework/Foundation artifacts.

## Build and test

Use JDK 21 or later. The Quarkus adapter and optional Identity bridge are aligned to Quarkus platform 4.0.2. From the repository root, after installing the Core prerequisites:

```bash
mvn -B -ntp -f document/pom.xml -pl numou-document,numou-document-application -am verify
mvn -B -ntp -f documents/pom.xml verify
mvn -B -ntp -f documents/pom.xml install
mvn -B -ntp -f document/pom.xml -pl numou-document-adapter -am verify
```

The first command verifies the Document domain and application contracts. The second verifies the storage SPI and local/S3 provider modules. The install command publishes those storage artifacts to the local Maven repository for the Quarkus adapter reactor. The final command compiles and tests the adapter together with its Document domain/application prerequisites on Quarkus 4. The adapter verification also runs PostgreSQL integration tests through Testcontainers; Docker must be available. These tests apply all Flyway migrations to a fresh PostgreSQL 16 database and exercise version-triggered scan enqueueing, tenant foreign-key isolation, concurrent `SKIP LOCKED` claims, and lease-fenced verdict writes.

The optional Identity bridge lives in `document-identity/`. After installing the Document adapter and publishing/installing `tech.kayys.numou:numou-identity-adapter:0.1.0-SNAPSHOT`, build it with:

```bash
mvn -B -ntp -f document-identity/pom.xml verify
```

The bridge uses the same Quarkus 4.0.2 platform as the core adapter and delegates permission evaluation to Identity's `AuthorizationService`; it must not copy or reimplement Identity authorization rules. The bridge is intentionally not included in the default reactor while the external Identity artifact is unavailable.

## Quarkus 4 migration notes

- Java 21 is the minimum supported runtime for Quarkus 4.
- The adapter uses the Quarkus 4.0.2 platform BOM and matching Maven plugin.
- Direct Mutiny SQL tuples are built incrementally when they exceed the generated `Tuple.of` overload limit; SQL placeholder order remains explicit and must match the statement.
- Review the Quarkus 4 migration guide before adding direct Vert.x, Jackson, Hibernate, or Quarkus extension APIs.

## Security and operational invariants

- A document version is immutable; a clean scan for one version never approves another.
- Only a trusted `CLEAN` verdict for the exact tenant, document ID, and version ID may authorize content delivery.
- `PENDING`, `FAILED`, and `INFECTED` remain unavailable to consumers.
- Storage keys and tenant ownership must be resolved server-side; upload metadata is not a security decision.
- Production storage must use the configured S3-compatible provider; local filesystem storage is for development and tests only.
- Outbox delivery is at-least-once. Consumers deduplicate by event ID.

## Trusted document delivery

The application layer exposes `DownloadDocumentHandler` as the only supported path for issuing a download capability. It requires tenant-scoped `document:download` authorization, resolves the document and immutable version from the tenant repository, and then requires a persisted `CLEAN` verdict for the exact tenant/document/version tuple before asking storage for a short-lived download URL. Archived and deleted documents are not downloadable. The raw storage key is never returned to the caller.

The scan-result lookup and storage download operations have fail-closed default implementations. A provider must explicitly implement both before downloads can succeed; a missing implementation, absent verdict, `PENDING`, `FAILED`, `INFECTED`, or mismatched verdict cannot issue a URL. Signed download URLs expire after five minutes. Provider adapters must enforce tenant-scoped key resolution and honor the requested expiry.


## Architecture and implementation governance

- [Architecture ownership and invariants](docs/ARCHITECTURE-OWNERSHIP.md) defines capability ownership, dependency rules, and security invariants.
- [Implementation roadmap](docs/IMPLEMENTATION-ROADMAP.md) defines the incremental delivery phases and verification gates.
- Before changing production behavior, verify the implementation against these documents and record source-backed findings; README claims are not a substitute for tests.
