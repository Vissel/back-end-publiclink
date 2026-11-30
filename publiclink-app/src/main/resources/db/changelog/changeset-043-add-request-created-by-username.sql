-- Changeset 043: who actually created a request, stored as a plain username.
--
--   created_by_username : the authenticated caller behind the request, i.e. the
--                        gateway-forwarded X-User-ID at generation time. That is
--                        the admin who generated the link for a seller, or the
--                        seller themselves on the self-service path.
--
-- The pre-existing created_by column cannot carry this: it is a foreign key to
-- `user`(user_id), and admin accounts deliberately have no row in that table, so
-- an admin-created request has nothing valid to point at and the value stayed
-- NULL on every row. An audit field must not depend on a business row existing,
-- hence a separate column with no FK. created_by is left in place untouched.
--
-- Nullable and deliberately NOT backfilled: rows written before this changeset
-- keep NULL, which the UI renders as an em dash instead of inventing a creator.

ALTER TABLE `request`
    ADD COLUMN created_by_username VARCHAR(50) NULL;

-- The admin environment list filters on this column (Created By search box).
CREATE INDEX idx_request_created_by_username ON `request` (created_by_username);
