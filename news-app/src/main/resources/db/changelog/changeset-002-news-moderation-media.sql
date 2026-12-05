-- News schema, changeset 002: moderation, reasoned deletion, editable media.
--
-- Additive only. changeset-001 stays untouched (editing an applied changeset
-- changes its checksum and breaks validation on every existing database).
--
-- What this changeset adds:
--   * news_post   : optimistic version, content revision, last editor, the full
--                   deletion story (when/who/why/which generation) so a soft
--                   delete can be explained on its direct link and restored.
--   * news_media  : replaces news_image as the write path. One table for
--                   IMAGE / VIDEO / FILE attachments with an `active` flag, so
--                   an edit can attach, detach or reorder without touching the
--                   stored bytes. Existing news_image rows are copied in
--                   place (same uuid, storage key, ordinal, metadata) and the
--                   old table is left behind read-only for rollback safety.
--   * news_moderation_request : an admin asking the poster to edit or delete
--                   before a deadline; one pending request per post.
--   * news_post_event         : append-only audit trail of every content,
--                   lifecycle, request and moderation action.
--   * news_outbox             : transactional outbox for the delivery fan-out
--                   (notification / chat / email), retried independently.

-- ---------------------------------------------------------------- news_post
ALTER TABLE news_post ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE news_post ADD COLUMN content_revision INT NOT NULL DEFAULT 0;
ALTER TABLE news_post ADD COLUMN last_edited_by VARCHAR(100) NULL;
ALTER TABLE news_post ADD COLUMN deleted_at DATETIME(3) NULL;
ALTER TABLE news_post ADD COLUMN deleted_by VARCHAR(100) NULL;
ALTER TABLE news_post ADD COLUMN deleted_actor_kind VARCHAR(20) NULL;
ALTER TABLE news_post ADD COLUMN deletion_reason VARCHAR(2000) NULL;
ALTER TABLE news_post ADD COLUMN deletion_reason_code VARCHAR(40) NULL;
ALTER TABLE news_post ADD COLUMN deletion_generation INT NOT NULL DEFAULT 0;

-- The restore lookup: deleted rows whose 24h window is still open.
CREATE INDEX idx_news_post_deleted_at ON news_post(deleted, deleted_at, id);

-- --------------------------------------------------------------- news_media
CREATE TABLE news_media (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  uuid        VARCHAR(36)  NOT NULL,
  post_id     BIGINT       NOT NULL,
  kind        VARCHAR(10)  NOT NULL,
  ordinal     INT          NOT NULL,
  file_name   VARCHAR(255) NOT NULL,
  mime_type   VARCHAR(100) NOT NULL,
  size_bytes  BIGINT       NOT NULL,
  width_px    INT          NOT NULL DEFAULT 0,
  height_px   INT          NOT NULL DEFAULT 0,
  storage_key VARCHAR(64)  NOT NULL,
  active      TINYINT      NOT NULL DEFAULT 1,
  detached_at DATETIME(3)  NULL,
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_news_media_uuid UNIQUE (uuid),
  CONSTRAINT fk_news_media_post FOREIGN KEY (post_id)
    REFERENCES news_post(id) ON DELETE CASCADE
);

CREATE INDEX idx_news_media_post ON news_media(post_id, active, ordinal);

-- Existing image metadata becomes media rows; the bytes never move because the
-- storage key is copied verbatim.
INSERT INTO news_media (uuid, post_id, kind, ordinal, file_name, mime_type,
                        size_bytes, width_px, height_px, storage_key, active, created_at)
SELECT uuid, post_id, 'IMAGE', ordinal, file_name, mime_type,
       size_bytes, width_px, height_px, storage_key, 1, created_at
FROM news_image;

-- --------------------------------------------------- news_moderation_request
-- pending_key is the post id while a request is PENDING and NULL once it is
-- terminal. A unique index over a nullable column is exactly "at most one
-- pending request per post" in both MySQL and H2, on top of the row locks the
-- mutation path takes.
CREATE TABLE news_moderation_request (
  id                        BIGINT AUTO_INCREMENT PRIMARY KEY,
  uuid                      VARCHAR(36)   NOT NULL,
  post_id                   BIGINT        NOT NULL,
  action                    VARCHAR(10)   NOT NULL,
  reason                    VARCHAR(2000) NOT NULL,
  requested_by              VARCHAR(100)  NOT NULL,
  deadline_at               DATETIME(3)   NOT NULL,
  created_at                DATETIME(3)   NOT NULL,
  status                    VARCHAR(30)   NOT NULL,
  baseline_content_revision INT           NOT NULL,
  baseline_post_version     BIGINT        NOT NULL,
  pending_key               BIGINT        NULL,
  completed_by              VARCHAR(100)  NULL,
  completed_actor_kind      VARCHAR(20)   NULL,
  completed_at              DATETIME(3)   NULL,
  completion_note           VARCHAR(500)  NULL,
  executed_at               DATETIME(3)   NULL,
  idempotency_key           VARCHAR(80)   NULL,
  CONSTRAINT uq_news_moderation_uuid UNIQUE (uuid),
  CONSTRAINT uq_news_moderation_pending UNIQUE (pending_key),
  CONSTRAINT uq_news_moderation_idem UNIQUE (requested_by, idempotency_key),
  CONSTRAINT fk_news_moderation_post FOREIGN KEY (post_id)
    REFERENCES news_post(id) ON DELETE CASCADE
);

-- The deadline worker's candidate scan.
CREATE INDEX idx_news_moderation_due ON news_moderation_request(status, deadline_at, id);
CREATE INDEX idx_news_moderation_post ON news_moderation_request(post_id, created_at);

-- --------------------------------------------------------- news_post_event
CREATE TABLE news_post_event (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  uuid           VARCHAR(36)   NOT NULL,
  post_id        BIGINT        NOT NULL,
  event_type     VARCHAR(40)   NOT NULL,
  actor_username VARCHAR(100)  NULL,
  actor_kind     VARCHAR(20)   NOT NULL,
  detail         VARCHAR(2000) NULL,
  occurred_at    DATETIME(3)   NOT NULL,
  CONSTRAINT uq_news_event_uuid UNIQUE (uuid),
  CONSTRAINT fk_news_event_post FOREIGN KEY (post_id)
    REFERENCES news_post(id) ON DELETE CASCADE
);

CREATE INDEX idx_news_event_post ON news_post_event(post_id, occurred_at);

-- ------------------------------------------------------------- news_outbox
CREATE TABLE news_outbox (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  uuid            VARCHAR(36)   NOT NULL,
  event_type      VARCHAR(60)   NOT NULL,
  payload         TEXT          NOT NULL,
  status          VARCHAR(20)   NOT NULL,
  attempts        INT           NOT NULL DEFAULT 0,
  next_attempt_at DATETIME(3)   NOT NULL,
  lease_until     DATETIME(3)   NULL,
  last_error      VARCHAR(1000) NULL,
  created_at      DATETIME(3)   NOT NULL,
  updated_at      DATETIME(3)   NOT NULL,
  CONSTRAINT uq_news_outbox_uuid UNIQUE (uuid)
);

CREATE INDEX idx_news_outbox_due ON news_outbox(status, next_attempt_at, id);
