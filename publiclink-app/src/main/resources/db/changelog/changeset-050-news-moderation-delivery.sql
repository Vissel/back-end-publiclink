-- Durable delivery receipt for news moderation asks.
--
-- news-app writes its outbox row in the same transaction as the request, then
-- retries delivery over its own schedule. This table is the receiving side's
-- record: one row per request UUID, which is what makes a retried delivery
-- idempotent (the unique key) and what lets the admin management page show what
-- actually happened on each channel.
--
-- Per-channel status rather than one overall status on purpose: the
-- notification can land while the poster has no email address, and the page must
-- be able to say "delivered to 2 of 3 channels" instead of a single ambiguous
-- value.

CREATE TABLE news_moderation_delivery (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
  request_uuid        VARCHAR(36)   NOT NULL,
  post_uuid           VARCHAR(36)   NULL,
  poster_username     VARCHAR(100)  NOT NULL,
  action              VARCHAR(10)   NOT NULL,
  reason              VARCHAR(2000) NOT NULL,
  deadline_at         VARCHAR(40)   NOT NULL,
  requested_by        VARCHAR(100)  NOT NULL,
  notification_status VARCHAR(20)   NOT NULL,
  chat_status         VARCHAR(20)   NOT NULL,
  email_status        VARCHAR(20)   NOT NULL,
  attempts            INT           NOT NULL DEFAULT 0,
  last_error          VARCHAR(1000) NULL,
  created_at          DATETIME(3)   NOT NULL,
  updated_at          DATETIME(3)   NOT NULL,
  CONSTRAINT uq_news_moderation_delivery UNIQUE (request_uuid)
);

CREATE INDEX idx_news_moderation_delivery_poster
  ON news_moderation_delivery(poster_username, created_at);
