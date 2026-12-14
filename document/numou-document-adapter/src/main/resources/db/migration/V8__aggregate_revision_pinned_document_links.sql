-- Evidence links can identify the exact revision of the external aggregate
-- whose state was reviewed. NULL preserves compatibility for pre-existing links.
ALTER TABLE document_links
    ADD COLUMN aggregate_revision BIGINT;

ALTER TABLE document_links
    ADD CONSTRAINT ck_document_links_aggregate_revision_non_negative
    CHECK (aggregate_revision IS NULL OR aggregate_revision >= 0);

-- Idempotency is scoped to the aggregate revision. The COALESCE expression
-- makes legacy NULL revision links unique as well (PostgreSQL NULLs are otherwise
-- distinct in unique indexes).
DROP INDEX IF EXISTS uq_document_links_legacy_relationship;
DROP INDEX IF EXISTS uq_document_links_versioned_relationship;

CREATE UNIQUE INDEX uq_document_links_legacy_relationship
    ON document_links (
        tenant_id, document_id, aggregate_type, aggregate_id, relationship,
        (COALESCE(aggregate_revision, -1))
    )
    WHERE document_version_id IS NULL;

CREATE UNIQUE INDEX uq_document_links_versioned_relationship
    ON document_links (
        tenant_id, document_id, document_version_id, aggregate_type, aggregate_id,
        relationship, (COALESCE(aggregate_revision, -1))
    )
    WHERE document_version_id IS NOT NULL;
