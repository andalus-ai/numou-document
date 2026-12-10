# Numou Document

Numou Document is the reusable document capability. It owns document identity, metadata, classification, immutable versions, lifecycle, evidence links, upload sessions, and version-scoped scan state. Binary storage is delegated to the separate storage SPI and provider adapters.

## Repository layout

- `document/`: domain, application use cases, and Quarkus/PostgreSQL/Kafka adapter.
- `documents/`: provider-neutral storage SPI, local and S3-compatible providers, and storage configuration.

These are separate Maven reactors because the Document application adapter has an external Identity integration dependency. The current `andalus-ai/numou-identity` repository does not yet publish the `numou-identity-adapter` Maven artifact, so the adapter reactor is not part of the green baseline until that contract is available.

## Build prerequisites

The repository consumes the shared `numou-parent`, `numou-framework`, and Foundation artifacts from [Numou Core](https://github.com/andalus-ai/numu). CI checks out a pinned Core revision and installs only the required parent/framework/Foundation artifacts.

## Build and test

From the repository root, after installing the Core prerequisites:

```bash
mvn -B -ntp -f document/pom.xml -pl numou-document,numou-document-application -am verify
mvn -B -ntp -f documents/pom.xml verify
```

The first command verifies the Document domain and application contracts. The second verifies the storage SPI and local/S3 provider modules.

The Quarkus adapter is intentionally excluded from the green baseline until Identity publishes `tech.kayys.numou:numou-identity-adapter:0.1.0-SNAPSHOT`. Do not replace that dependency with local Identity internals or duplicate Identity authorization logic. Before building the adapter locally, install the storage SPI/provider reactor first with `mvn -B -ntp -f documents/pom.xml install -DskipTests`; the adapter consumes the published storage configuration artifact. The adapter reactor still requires the published Identity artifact.

## Security and operational invariants

- A document version is immutable; a clean scan for one version never approves another.
- Only a trusted `CLEAN` verdict for the exact tenant, document ID, and version ID may authorize content delivery.
- `PENDING`, `FAILED`, and `INFECTED` remain unavailable to consumers.
- Storage keys and tenant ownership must be resolved server-side; upload metadata is not a security decision.
- Production storage must use the configured S3-compatible provider; local filesystem storage is for development and tests only.
- Outbox delivery is at-least-once. Consumers deduplicate by event ID.

## Trusted document delivery

The application layer exposes `DownloadDocumentHandler` as the only supported
path for issuing a download capability. It requires tenant-scoped
`document:download` authorization, resolves the document and immutable version
from the tenant repository, and then requires a persisted `CLEAN` verdict for
the exact tenant/document/version tuple before asking storage for a short-lived
download URL. Archived and deleted documents are not downloadable. The raw
storage key is never returned to the caller.

The scan-result lookup and storage download operations have fail-closed default
implementations. A provider must explicitly implement both before downloads
can succeed; a missing implementation, absent verdict, `PENDING`, `FAILED`,
`INFECTED`, or mismatched verdict cannot issue a URL. Signed download URLs
expire after five minutes. Provider adapters must enforce tenant-scoped key
resolution and honor the requested expiry.
