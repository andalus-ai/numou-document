package tech.kayys.numou.document.adapter.outbound.postgres;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.flywaydb.core.Flyway;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
class DocumentPostgresIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine")
                    .withDatabaseName("numou_document")
                    .withUsername("document")
                    .withPassword("document");

    @BeforeAll
    static void migrateEmptyDatabase() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    void all_migrations_apply_to_an_empty_postgres_database() throws Exception {
        try (var connection = connect();
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                     "SELECT version FROM flyway_schema_history WHERE success = true ORDER BY installed_rank DESC LIMIT 1")) {
            assertTrue(result.next());
            assertEquals("8", result.getString(1));
        }
    }

    @Test
    void inserting_an_immutable_version_atomically_creates_pending_verdict_and_scan_job() throws Exception {
        var tenant = UUID.randomUUID();
        var document = UUID.randomUUID();
        var version = UUID.randomUUID();
        insertDocumentAndVersion(tenant, document, version);

        try (var connection = connect()) {
            assertEquals(1, count(connection,
                    "SELECT count(*) FROM document_version_scan_results WHERE tenant_id = '" + tenant
                            + "' AND document_id = '" + document + "' AND document_version_id = '" + version
                            + "' AND scan_status = 'PENDING'"));
            assertEquals(1, count(connection,
                    "SELECT count(*) FROM document_scan_jobs WHERE tenant_id = '" + tenant
                            + "' AND document_id = '" + document + "' AND document_version_id = '" + version
                            + "' AND status = 'PENDING'"));
        }
    }

    @Test
    void composite_foreign_keys_reject_cross_tenant_document_versions() throws Exception {
        var ownerTenant = UUID.randomUUID();
        var otherTenant = UUID.randomUUID();
        var document = UUID.randomUUID();
        insertDocument(ownerTenant, document);

        try (var connection = connect();
             var statement = connection.prepareStatement("""
                     INSERT INTO document_versions
                         (id, tenant_id, document_id, version_number, sha256_hash, storage_key, created_at)
                     VALUES (?, ?, ?, 1, ?, ?, CURRENT_TIMESTAMP)
                     """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, otherTenant);
            statement.setObject(3, document);
            statement.setString(4, "a".repeat(64));
            statement.setString(5, "tenant/" + otherTenant + "/document/" + document + "/v1");
            assertThrows(SQLException.class, statement::executeUpdate);
        }
    }

    @Test
    void scan_job_claim_query_skips_rows_locked_by_another_worker() throws Exception {
        var tenant = UUID.randomUUID();
        var document = UUID.randomUUID();
        insertDocumentAndVersion(tenant, document, UUID.randomUUID());

        try (var workerOne = connect(); var workerTwo = connect()) {
            workerOne.setAutoCommit(false);
            workerTwo.setAutoCommit(false);
            var jobId = findJob(tenant, document, findVersion(tenant, document));
            assertNotNull(jobId);
            assertEquals(jobId, selectClaimableJob(workerOne, jobId));
            assertEquals(null, selectClaimableJob(workerTwo, jobId),
                    "a concurrent worker must skip the row locked by worker one");

            workerOne.commit();
            assertEquals(jobId, selectClaimableJob(workerTwo, jobId));
            workerTwo.commit();
        }
    }

    @Test
    void fenced_scan_verdict_rejects_wrong_or_expired_lease_tokens() throws Exception {
        var tenant = UUID.randomUUID();
        var document = UUID.randomUUID();
        var version = UUID.randomUUID();
        insertDocumentAndVersion(tenant, document, version);
        var job = findJob(tenant, document, version);
        var currentToken = UUID.randomUUID();
        setLease(job, currentToken, Instant.now().plusSeconds(60));

        assertEquals(0, saveFencedVerdict(job, tenant, document, version,
                UUID.randomUUID(), "CLEAN"));

        assertEquals(1, saveFencedVerdict(job, tenant, document, version,
                currentToken, "CLEAN"));

        var expiredDocument = UUID.randomUUID();
        var expiredVersion = UUID.randomUUID();
        insertDocumentAndVersion(tenant, expiredDocument, expiredVersion);
        var expiredJob = findJob(tenant, expiredDocument, expiredVersion);
        var expiredToken = UUID.randomUUID();
        setLease(expiredJob, expiredToken, Instant.now().minusSeconds(5));

        assertEquals(0, saveFencedVerdict(expiredJob, tenant, expiredDocument, expiredVersion,
                expiredToken, "CLEAN"));
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void insertDocumentAndVersion(UUID tenant, UUID document, UUID version) throws SQLException {
        insertDocument(tenant, document);
        try (var connection = connect();
             var statement = connection.prepareStatement("""
                     INSERT INTO document_versions
                         (id, tenant_id, document_id, version_number, sha256_hash, storage_key, created_at)
                     VALUES (?, ?, ?, 1, ?, ?, CURRENT_TIMESTAMP)
                     """)) {
            statement.setObject(1, version);
            statement.setObject(2, tenant);
            statement.setObject(3, document);
            statement.setString(4, "b".repeat(64));
            statement.setString(5, "tenant/" + tenant + "/document/" + document + "/v1");
            statement.executeUpdate();
        }
    }

    private static void insertDocument(UUID tenant, UUID document) throws SQLException {
        try (var connection = connect();
             var statement = connection.prepareStatement("""
                     INSERT INTO documents
                         (id, tenant_id, document_type, classification, status, filename, content_type, file_size)
                     VALUES (?, ?, 'GENERIC', 'INTERNAL', 'ACTIVE', 'evidence.pdf', 'application/pdf', 128)
                     """)) {
            statement.setObject(1, document);
            statement.setObject(2, tenant);
            statement.executeUpdate();
        }
    }

    private static long count(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getLong(1);
        }
    }

    private static UUID selectClaimableJob(Connection connection, UUID jobId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT id
                FROM document_scan_jobs
                WHERE id = ? AND next_attempt_at <= CURRENT_TIMESTAMP
                  AND (status = 'PENDING' OR (status = 'PROCESSING' AND lease_until <= CURRENT_TIMESTAMP))
                ORDER BY created_at, id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """)) {
            statement.setObject(1, jobId);
            try (var result = statement.executeQuery()) {
                return result.next() ? result.getObject(1, UUID.class) : null;
            }
        }
    }

    private static UUID findVersion(UUID tenant, UUID document) throws SQLException {
        try (var connection = connect();
             var statement = connection.prepareStatement(
                     "SELECT id FROM document_versions WHERE tenant_id = ? AND document_id = ?")) {
            statement.setObject(1, tenant);
            statement.setObject(2, document);
            try (var result = statement.executeQuery()) {
                assertTrue(result.next());
                return result.getObject(1, UUID.class);
            }
        }
    }

    private static UUID findJob(UUID tenant, UUID document, UUID version) throws SQLException {
        try (var connection = connect();
             var statement = connection.prepareStatement("""
                     SELECT id FROM document_scan_jobs
                     WHERE tenant_id = ? AND document_id = ? AND document_version_id = ?
                     """)) {
            statement.setObject(1, tenant);
            statement.setObject(2, document);
            statement.setObject(3, version);
            try (var result = statement.executeQuery()) {
                assertTrue(result.next());
                return result.getObject(1, UUID.class);
            }
        }
    }

    private static void setLease(UUID job, UUID token, Instant leaseUntil) throws SQLException {
        try (var connection = connect();
             var statement = connection.prepareStatement("""
                     UPDATE document_scan_jobs
                     SET status = 'PROCESSING', lease_token = ?, lease_until = ?, attempt_count = 1
                     WHERE id = ?
                     """)) {
            statement.setObject(1, token);
            statement.setTimestamp(2, Timestamp.from(leaseUntil));
            statement.setObject(3, job);
            assertEquals(1, statement.executeUpdate());
        }
    }

    private static int saveFencedVerdict(
            UUID job, UUID tenant, UUID document, UUID version, UUID token, String status) throws SQLException {
        try (var connection = connect();
             var statement = connection.prepareStatement("""
                     WITH owned_job AS (
                         SELECT id FROM document_scan_jobs
                         WHERE id = ? AND tenant_id = ? AND document_id = ? AND document_version_id = ?
                           AND status = 'PROCESSING' AND lease_token = ? AND lease_until > clock_timestamp()
                         FOR UPDATE
                     )
                     INSERT INTO document_version_scan_results (
                         tenant_id, document_id, document_version_id, scan_status,
                         scanner, scanned_at, updated_at
                     )
                     SELECT ?, ?, ?, ?, 'integration-test-scanner', clock_timestamp(), clock_timestamp()
                     FROM owned_job
                     ON CONFLICT (tenant_id, document_id, document_version_id)
                     DO UPDATE SET scan_status = EXCLUDED.scan_status,
                         scanner = EXCLUDED.scanner, scanned_at = EXCLUDED.scanned_at,
                         updated_at = EXCLUDED.updated_at
                     WHERE document_version_scan_results.scan_status NOT IN ('CLEAN', 'INFECTED')
                       AND document_version_scan_results.scan_status = 'PENDING'
                     """)) {
            statement.setObject(1, job);
            statement.setObject(2, tenant);
            statement.setObject(3, document);
            statement.setObject(4, version);
            statement.setObject(5, token);
            statement.setObject(6, tenant);
            statement.setObject(7, document);
            statement.setObject(8, version);
            statement.setString(9, status);
            return statement.executeUpdate();
        }
    }
}
