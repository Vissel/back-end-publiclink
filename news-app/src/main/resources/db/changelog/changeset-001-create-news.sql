-- News schema, changeset 001 (owner: news-app only).
--
-- Community news feed: posts (NEWS, any logged-in user) and guidelines
-- (GUIDELINE, admin-only, pinned at the top of the feed). Comments live in
-- comment-app against (target_type='POST'|'GUIDELINE', target_id=uuid) — no
-- cross-database FK here or there, exactly like the product comments in use
-- today.
--
-- Vote model (Reddit-style): one row per (post, username) carrying +1 or -1.
-- up_count/down_count/score are denormalised on the post and move by the
-- deltas of each toggle/flip, so the two feed sorts (new, top) stay plain
-- indexed ORDER BYs. score = up_count - down_count is maintained by the
-- application in the same transaction as the vote row.
--
-- Author snapshot: author_username comes ONLY from the gateway-forwarded
-- X-User-ID (never the body); author_display_name is resolved at write time
-- so history keeps the name the post was created under.
--
-- Images: bytes live on this host's disk under news.upload-dir named by a
-- random storage key; these rows carry the metadata (including the natural
-- pixel dimensions the frontend collage layout is computed from — 0 means
-- "not decodable here", e.g. WebP without an ImageIO reader) and the public
-- download endpoint serves them (the unguessable uuid is the capability).
--
-- Soft delete: deleted=1 keeps the row so its comment thread and share link
-- stay explainable; the UI renders a "deleted" placeholder.

CREATE TABLE news_post (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
  uuid                VARCHAR(36)  NOT NULL,
  post_type           VARCHAR(20)  NOT NULL,
  title               VARCHAR(300) NOT NULL,
  body                TEXT         NULL,
  author_username     VARCHAR(100) NOT NULL,
  author_display_name VARCHAR(255) NULL,
  up_count            INT          NOT NULL DEFAULT 0,
  down_count          INT          NOT NULL DEFAULT 0,
  score               INT          NOT NULL DEFAULT 0,
  share_count         INT          NOT NULL DEFAULT 0,
  deleted             TINYINT      NOT NULL DEFAULT 0,
  edited_at           DATETIME(3)  NULL,
  created_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_news_post_uuid UNIQUE (uuid)
);

-- The two feed sorts, keyset-paged: newest first / highest score first.
CREATE INDEX idx_news_feed_new ON news_post(post_type, deleted, created_at, id);
CREATE INDEX idx_news_feed_top ON news_post(post_type, deleted, score, id);

-- One viewer's current reaction on one post; the unique pair is what makes
-- the vote a toggle instead of an append-only tally.
CREATE TABLE news_vote (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  post_id    BIGINT       NOT NULL,
  username   VARCHAR(100) NOT NULL,
  vote       TINYINT      NOT NULL,
  created_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_news_vote_post_user UNIQUE (post_id, username),
  CONSTRAINT fk_news_vote_post FOREIGN KEY (post_id)
    REFERENCES news_post(id) ON DELETE CASCADE
);

CREATE INDEX idx_news_vote_username ON news_vote(username, post_id);

-- Metadata of one image of a post. ordinal keeps the uploader's order (the
-- collage renders in it). Mirrors comment_attachment minus kind/file_name:
-- news accepts images only.
CREATE TABLE news_image (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  uuid        VARCHAR(36)  NOT NULL,
  post_id     BIGINT       NOT NULL,
  ordinal     INT          NOT NULL,
  file_name   VARCHAR(255) NOT NULL,
  mime_type   VARCHAR(100) NOT NULL,
  size_bytes  BIGINT       NOT NULL,
  width_px    INT          NOT NULL,
  height_px   INT          NOT NULL,
  storage_key VARCHAR(64)  NOT NULL,
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_news_image_uuid UNIQUE (uuid),
  CONSTRAINT fk_news_image_post FOREIGN KEY (post_id)
    REFERENCES news_post(id) ON DELETE CASCADE
);

CREATE INDEX idx_news_image_post ON news_image(post_id, ordinal);
