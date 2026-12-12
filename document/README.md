# Numou Document Storage

`DocumentStoragePort` has a local filesystem implementation for development and
tests and an S3-compatible implementation for production deployments.

The local adapter is disabled in the `prod` Quarkus build profile. Production
must be built with the build-time property
`numou.document.storage=s3`; otherwise the application fails closed instead of
silently storing documents on a local disk. Configure the S3 adapter with:

```properties
numou.document.s3.bucket=${DOCUMENT_S3_BUCKET}
numou.document.s3.region=${DOCUMENT_S3_REGION:us-east-1}
numou.document.s3.endpoint=${DOCUMENT_S3_ENDPOINT:}
numou.document.s3.path-style=${DOCUMENT_S3_PATH_STYLE:false}
numou.document.max-upload-bytes=${DOCUMENT_MAX_UPLOAD_BYTES:104857600}
```

Credentials use the AWS SDK default provider chain. Set an endpoint and
path-style access for compatible services such as MinIO. Upload targets include
the signed `Content-Type` and `If-None-Match` headers; clients must send those
headers as returned. The conditional write prevents a presigned target from
overwriting an object that has already been uploaded. Completion re-reads and
hashes the object before persisting document metadata. This implementation
uses single-part `PutObject`, so configured upload limits cannot exceed 5 GB.

The local adapter returns its one-time credential in the `X-Upload-Token`
header, not in the URL, to avoid leaking it through URL logs and referrers.

The authenticated API creates and completes uploads at:

```text
POST /api/v1/tenants/{tenantId}/documents/upload-sessions
POST /api/v1/tenants/{tenantId}/documents/upload-sessions/{uploadSessionId}/complete
```

Both operations require the identity permission `document.create` for an
active tenant member. The document adapter reuses Identity's principal
resolution and authorization service; applications composing document support
must include the identity adapter and its OIDC configuration.

Document domain events are recorded in the same database transaction as the
document/session writes. A scheduled outbox worker claims messages with
PostgreSQL `FOR UPDATE SKIP LOCKED`, leases them for 30 minutes, and publishes
up to ten at a time to Kafka topic `document.events`. Failed deliveries use capped
exponential retry and move to `DEAD` after the configured attempt limit; the
event ID is included in the envelope for consumer-side deduplication. Delivery
is at-least-once, so consumers must deduplicate by `eventId`.

## Version-scoped malware scanning

Every immutable document version has its own scan state. Migration
`V7__document_version_scan_state.sql` creates a pending scan result and durable
scan job for existing versions, and a database trigger creates both for every
new version. A clean verdict for an older version never approves a newer one.

The application exposes a provider-neutral `DocumentScanner` port and
`ScanDocumentVersionHandler`. The handler loads the document through the
tenant-scoped repository, resolves the exact immutable version, passes its
storage key and SHA-256 to the scanner, and persists the verdict and
`document.version-scan-completed` event within the host unit of work.
The PostgreSQL result repository allows PENDING to become a verdict, permits
newer FAILED results to be retried, and treats CLEAN and INFECTED as terminal.

The default scanner adapter is deliberately fail-closed: until a host installs
a real scanner implementation, it returns `FAILED / SCANNER_NOT_CONFIGURED`.
It never returns CLEAN. The durable scan-job claimant/lease worker, production
scanner integration, operational retry/dead-letter policy, and downstream
Feedback event consumer are still pending. Therefore scan orchestration is
implemented, but end-to-end malware scanning is not yet operational. A host
must not expose an attachment until it has consumed a trusted CLEAN result for
the exact tenant, document ID, and document version ID.

## Trusted download providers

The PostgreSQL scan-result adapter now reads verdicts by the full
`tenant_id + document_id + document_version_id` key. The S3-compatible storage
adapter creates a presigned GET URL only when the supplied storage key belongs
to the requested tenant. Download URLs are limited to five minutes and request
attachment disposition. Local storage intentionally retains the fail-closed
default until an authenticated local download endpoint is implemented.

This adapter depends on migration
`V7__document_version_scan_state.sql` from M2 (PR #2), which creates
`document_version_scan_results` with a composite tenant/document/version key
and referential integrity to the immutable document version. Merge/deploy M2
before enabling the M3/M4 download flow. The current CI workflow still does not
compile the Quarkus adapter, so provider-level integration verification remains
a release prerequisite.
