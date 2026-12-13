-- Changeset 053: stable, descriptive short public links.
--
-- The shareable address used to be the bare JWT (/publink?token=<jwt>): several
-- hundred characters long, and different every time the link is re-minted
-- (extend / reactivate), which is bad for sharing and bad for search engines.
-- Each environment now owns a slug built from the seller name, the product
-- title and a random suffix. The shareable URL is /s/<slug>, the gateway maps
-- it to publiclink-app, and the JWT stays server-side; the page URL is
-- /p/<slug>, so the token never appears in the browser address bar.
--
-- Nullable on purpose: rows created before this changeset are backfilled by
-- the application (SlugBackfillRunner), because slugifying Vietnamese names
-- (diacritics) cannot be expressed in portable SQL.
--
-- Both steps are guarded so the changeset is safe to re-run against a
-- database that already carries the column or the index.

SET @add_slug := (SELECT IF(
        EXISTS (SELECT 1 FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'sale_environment'
                  AND COLUMN_NAME = 'slug'),
        'DO 0',
        'ALTER TABLE sale_environment ADD COLUMN slug VARCHAR(160) NULL AFTER public_link'));
PREPARE add_slug_stmt FROM @add_slug;
EXECUTE add_slug_stmt;
DEALLOCATE PREPARE add_slug_stmt;

-- MySQL allows many NULLs under a UNIQUE key, so legacy rows stay insertable
-- until the backfill touches them.
SET @add_slug_uk := (SELECT IF(
        EXISTS (SELECT 1 FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'sale_environment'
                  AND INDEX_NAME = 'uk_sale_env_slug'),
        'DO 0',
        'ALTER TABLE sale_environment ADD UNIQUE KEY uk_sale_env_slug (slug)'));
PREPARE add_slug_uk_stmt FROM @add_slug_uk;
EXECUTE add_slug_uk_stmt;
DEALLOCATE PREPARE add_slug_uk_stmt;
