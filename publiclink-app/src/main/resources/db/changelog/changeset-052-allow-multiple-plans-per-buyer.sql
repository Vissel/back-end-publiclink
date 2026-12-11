-- Changeset 052: one buyer may hold several plans on the same yoga page.
--
-- A buyer can pay for more classes, so the (env_id, buyer_username) uniqueness
-- added in changeset 027 has to go. Application code now decides what a new
-- plan does when the buyer already owns one: a DAYS package that is still valid
-- (today is not after its valid_until) is continued rather than overlapped, an
-- expired history starts the new window today, and BOOKINGS packages simply add
-- their quota up.
--
-- ORDER MATTERS. MySQL adopted uq_spp_buyer_env (whose leading column is
-- env_id) as the index backing the fk_spp_env foreign key from changeset 027,
-- so dropping it while it is the only env_id index fails with error 1553
-- "Cannot drop index 'uq_spp_buyer_env': needed in a foreign key constraint".
-- The replacement index therefore has to exist FIRST; it also keeps the
-- (env_id, buyer_username) list lookup fast now that several rows can match.
--
-- Both steps are guarded so the changeset is safe to re-run against a database
-- that already has one of the two indexes.

-- 1) Replacement index for the foreign key and for the new list lookup.
SET @add_idx := (SELECT IF(
        EXISTS (SELECT 1 FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'seller_payment_plan'
                  AND INDEX_NAME = 'idx_spp_env_buyer'),
        'DO 0',
        'CREATE INDEX idx_spp_env_buyer ON seller_payment_plan (env_id, buyer_username)'));
PREPARE add_idx_stmt FROM @add_idx;
EXECUTE add_idx_stmt;
DEALLOCATE PREPARE add_idx_stmt;

-- 2) Only now is the unique index free to go.
SET @drop_idx := (SELECT IF(
        EXISTS (SELECT 1 FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'seller_payment_plan'
                  AND INDEX_NAME = 'uq_spp_buyer_env'),
        'ALTER TABLE seller_payment_plan DROP INDEX uq_spp_buyer_env',
        'DO 0'));
PREPARE drop_idx_stmt FROM @drop_idx;
EXECUTE drop_idx_stmt;
DEALLOCATE PREPARE drop_idx_stmt;
