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
It never returns CLEAN. The durable scan-job worker claims jobs with PostgreSQL
SKIP LOCKED, per-claim lease tokens, bounded concurrency, a scan timeout shorter
than the lease, exponential retry, and terminal DEAD handling after the
configured attempt limit.

**M5 lease fencing:** worker commands now carry the scan-job ID and lease token
through the application handler. PostgreSQL locks the exact job row and checks
tenant, document, version, token, PROCESSING state, and an unexpired lease in
the same statement that writes the verdict. The scan-completed outbox event is
appended only when that fenced write succeeds. An expired or reclaimed worker
therefore cannot publish a stale CLEAN/INFECTED decision. Non-worker callers
retain the original API; adapters that do not implement atomic fencing fail
closed for leased commands.

Configure `numou.document.scan.poll-interval`,
`numou.document.scan.batch-size`, and `numou.document.scan.max-attempts`.

## M6 ClamAV streaming scanner

The Quarkus adapter now includes a ClamAV `clamd` INSTREAM provider. It reads
the exact tenant-scoped object from `DocumentStorage` and streams it to clamd
in 64 KiB chunks on the Mutiny worker pool; it does not load the complete
document into heap memory. The adapter computes SHA-256 while streaming and
returns FAILED if the actual digest differs from the immutable version digest
or the storage provider's recorded digest. Missing objects, scanner timeouts,
protocol errors, and objects above the configured scan limit also fail closed.
A clamd `FOUND` response becomes INFECTED; only `OK` becomes CLEAN.

Configure the scanner endpoint and bounds:

```properties
numou.document.scan.clamav.host=${DOCUMENT_CLAMAV_HOST:localhost}
numou.document.scan.clamav.port=${DOCUMENT_CLAMAV_PORT:3310}
numou.document.scan.clamav.connect-timeout=${DOCUMENT_CLAMAV_CONNECT_TIMEOUT:3s}
numou.document.scan.clamav.read-timeout=${DOCUMENT_CLAMAV_READ_TIMEOUT:5m}
numou.document.scan.clamav.max-bytes=${DOCUMENT_CLAMAV_MAX_BYTES:104857600}
```

The clamd `StreamMaxLength` must be at least `DOCUMENT_CLAMAV_MAX_BYTES`.
The application adapter wires the configured storage SPI using
`numou.document.storage` (`local`, `s3`, or `rustfs`) and the existing
`numou.document.s3.*` settings. Production must use S3/RustFS over HTTPS and
must supply credentials through the AWS SDK provider chain or explicit
access-key settings. Do not expose clamd's TCP port publicly; allow access only
from the document service network.

The scanner returns `FAILED / CLAMAV_UNAVAILABLE` for connection and I/O
failures, so the durable scan worker retries and eventually dead-letters
according to its existing policy. The scanner remains provider-neutral at the
application boundary: another engine can implement `DocumentScanner` and
replace the ClamAV bean. The default unavailable scanner is retained for
compositions that do not install a real provider.

A downstream Feedback event consumer and PostgreSQL/ClamAV/MinIO end-to-end
integration suite remain follow-ups. A host must not expose an attachment until
it has consumed a trusted CLEAN result for the exact tenant, document ID, and
document version ID.

## M7 ClamAV protocol hardening

ClamAV verdicts are accepted only when the daemon sends a NUL-terminated
response matching the documented `stream: OK` or `stream: <signature> FOUND`
shape. EOF before the terminator, an oversized response, an unexpected prefix,
or an empty infection signature is a protocol failure and cannot produce CLEAN.
The scanner also compares the streamed byte count with the storage object's
declared content length before accepting a verdict, in addition to checking
the immutable version SHA-256 and any storage-recorded SHA-256.

These checks are deliberately fail-closed. Protocol and metadata inconsistencies
produce FAILED scan results and flow through the durable worker retry/dead-letter
policy. They do not create a CLEAN decision or a trusted download capability.
