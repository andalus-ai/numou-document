# M01 Source-Level Audit Findings

**Status:** Partial. Maven reactor descriptors and repository governance files inspected. Domain/application Java source, migrations, CI and runtime tests remain unverified.

## 1. Verified reactor topology

### Document reactor (`document/pom.xml`)
- `numou-document`: domain; depends on `numou-foundation`.
- `numou-document-application`: application; depends on Document domain and `numou-foundation-application`.
- `numou-document-adapter`: Quarkus adapter; depends on application and storage configuration.

The adapter POM declares Quarkus REST/Jackson, Hibernate Reactive Panache, reactive PostgreSQL, JDBC PostgreSQL, Flyway, Arc, Kafka messaging, scheduler, AWS S3 and URL connection client dependencies.

### Storage reactor (`documents/pom.xml`)
- `numou-document-storage-spi`
- `numou-document-storage-local`
- `numou-document-storage-s3`
- `numou-document-storage-config`

Local and S3 providers depend on the SPI. Configuration composes the SPI and both providers.

### Optional Identity bridge
`document-identity/pom.xml` is a separate reactor depending on the Document adapter and published `numou-identity-adapter`, with Quarkus 4.0.2. This preserves an optional integration boundary.

## 2. Verified findings

### M01-001 — AWS SDK version drift
**Status:** Verified in POM descriptors.

- `document/numou-document-adapter/pom.xml` sets `aws.sdk.version=2.30.15`.
- `documents/numou-document-storage-s3/pom.xml` directly declares S3 and URL connection client at `2.31.54`.

**Risk:** If both versions enter one runtime dependency graph, Maven mediation may select a version different from the one expected by a provider. This increases runtime compatibility and patching risk.

**Action:** Inspect AWS SDK imports and the effective dependency tree before changing anything. Then align SDK artifacts through one shared property or AWS SDK BOM. Do not remove adapter dependencies until source usage proves they are redundant.

### M01-002 — Storage provider composition
**Status:** Verified in POM descriptors.

The storage configuration artifact depends on SPI, local and S3 providers. This is a reasonable bundled configuration, but production artifact composition and provider selection need verification.

**Action:** Confirm provider selection is explicit and unsupported production configuration fails startup. Never silently fall back to local storage. Consider whether local provider can be excluded from production packaging without weakening development ergonomics.

### M01-003 — Potential duplicated AWS responsibility
**Status:** Verified dependency declarations; source usage unknown.

The adapter depends on storage configuration and also directly declares AWS SDK artifacts, while the S3 provider independently declares AWS SDK artifacts.

**Action:** Inspect imports and injection points. Keep SDK ownership in the S3 provider if no adapter code directly requires it; otherwise document the adapter-owned use and align versions.

### M01-004 — Multi-reactor build orchestration
**Status:** Verified in README and Maven descriptors.

README prescribes separate Document and storage builds, installing storage artifacts before adapter verification. The repository consumes pinned Numou Core parent/framework/Foundation artifacts.

**Action:** Verify CI workflow, pinned Core revision, artifact installation sequence and reproducibility. Do not claim CI is green without workflow evidence.

## 3. Boundary assessment

| Boundary | Descriptor evidence | Assessment |
|---|---|---|
| Domain → Foundation | Domain POM | Intended dependency is appropriate; inspect imports |
| Application → Domain + Foundation application | Application POM | Appropriate layering |
| Adapter → Application + storage config | Adapter POM | Appropriate composition boundary |
| Storage providers → SPI | Provider POMs | Good separation |
| Storage config → providers | Config POM | Explicit provider composition |
| Identity bridge → published Identity adapter | Separate POM | Good optional integration |

POM declarations do not prove package-level purity. Java imports and dependency analysis remain outstanding.

## 4. Outstanding source audit checklist

- [ ] Domain lifecycle state and allowed transitions
- [ ] Tenant scoping in every repository query and unique constraint
- [ ] Optimistic concurrency and stale update handling
- [ ] Upload completion idempotency and server-side digest verification
- [ ] Scan lease fencing and exact tenant/document/version binding
- [ ] Download authorization and fail-closed behavior
- [ ] Flyway migration inventory, version collisions and tenant foreign keys
- [ ] Outbox atomicity, retries and consumer idempotency
- [ ] Storage key isolation, signed URL expiry and local-provider safeguards
- [ ] Test coverage and Testcontainers execution in CI
- [ ] CI workflows, pinned Core revision and actual Maven commands
- [ ] Quarkus 4 / Java 21 compatibility and dependency convergence

## 5. Next actions

1. Inspect domain and application source for lifecycle and concurrency.
2. Inspect migrations and persistence adapters for tenant constraints.
3. Trace upload, scan and download paths end-to-end.
4. Inspect storage provider implementations and runtime configuration.
5. Inspect CI and execute the documented Maven sequence where a build environment is available.
6. Align dependency versions only after source usage and effective dependency trees are understood.

No production code or migration should be changed based solely on this partial descriptor audit.
