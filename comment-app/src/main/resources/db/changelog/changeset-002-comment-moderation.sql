-- Comment schema, changeset 002: moderation reasons and audit.
--
-- Additive only; changeset-001 stays untouched.
--
-- A comment is still soft-deleted (the row stays so its children remain
-- reachable), but the deletion now records WHO deleted it, as WHAT KIND of
-- actor, WHEN, and WHY. The reason is what the reader sees in the comment's own
-- place: "this comment was deleted because it was inappropriate" by default, or
-- the administrator's own words.
--
-- Existing deleted rows have no reason and no actor. They keep rendering the
-- generic placeholder they always did; no historical deletion is retroactively
-- blamed on misconduct.

ALTER TABLE comment ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE comment ADD COLUMN deletion_reason VARCHAR(2000) NULL;
ALTER TABLE comment ADD COLUMN deletion_reason_code VARCHAR(40) NULL;
ALTER TABLE comment ADD COLUMN deleted_at DATETIME(3) NULL;
ALTER TABLE comment ADD COLUMN deleted_by VARCHAR(100) NULL;
ALTER TABLE comment ADD COLUMN deletion_actor_kind VARCHAR(20) NULL;

-- Append-only trail of moderator actions on comments, so "who removed this and
-- why" survives even though the row itself only keeps the latest deletion.
CREATE TABLE comment_moderation_event (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  uuid           VARCHAR(36)   NOT NULL,
  comment_id     BIGINT        NOT NULL,
  event_type     VARCHAR(40)   NOT NULL,
  actor_username VARCHAR(100)  NULL,
  actor_kind     VARCHAR(20)   NOT NULL,
  detail         VARCHAR(2000) NULL,
  occurred_at    DATETIME(3)   NOT NULL,
  CONSTRAINT uq_comment_event_uuid UNIQUE (uuid),
  CONSTRAINT fk_comment_event_comment FOREIGN KEY (comment_id)
    REFERENCES comment(id) ON DELETE CASCADE
);

CREATE INDEX idx_comment_event_comment ON comment_moderation_event(comment_id, occurred_at);
