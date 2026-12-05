-- Changeset 049: product image/video bytes move off the picture row and onto the
-- publiclink-app host disk.
--
-- Until now every product attachment was a base64 data URI inside picture.data
-- (LONGTEXT), so every sale-space read dragged the whole gallery through the
-- database and the JSON response, and no attachment could ever be cached,
-- requested partially or streamed. The asset row keeps the metadata of one file
-- whose bytes live under product.upload-dir named by a random storage key - the
-- same shape news-app, comment-app and chat-app already use.
--
-- picture.data is deliberately NOT dropped and NOT cleared: rows written before
-- this release stay readable through the legacy inline path, and the backfill
-- (ProductMediaBackfill) only ever ADDS an asset reference. An asset is therefore
-- either READY (uploaded, not yet attached to a product) or BOUND.
--
-- No foreign key from picture.asset_id: product removal must never cascade into
-- media ownership, and the storage-management service owns file lifecycle.
CREATE TABLE IF NOT EXISTS product_media_asset (
    uuid VARCHAR(36) NOT NULL PRIMARY KEY,
    request_uuid VARCHAR(36) NULL,
    owner_username VARCHAR(50) NULL,
    storage_key VARCHAR(80) NOT NULL,
    media_type VARCHAR(10) NOT NULL,
    mime_type VARCHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    sha256 CHAR(64) NULL,
    state VARCHAR(10) NOT NULL DEFAULT 'READY',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    bound_at TIMESTAMP NULL,
    CONSTRAINT uq_product_media_storage_key UNIQUE (storage_key),
    KEY idx_product_media_request (request_uuid, state)
);

ALTER TABLE picture ADD COLUMN asset_id VARCHAR(36) NULL;
ALTER TABLE picture ADD KEY idx_picture_asset (asset_id);
