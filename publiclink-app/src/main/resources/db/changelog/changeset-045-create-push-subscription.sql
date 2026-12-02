-- Changeset 045: browser push subscriptions for the notification bell.
--
-- The in-app bell only reaches a signed-in, open tab: NotificationService is
-- polled every 60s, so a payment confirmation or a plan activation is invisible
-- to an administrator who closed the browser. A push subscription is what lets
-- NotificationPushDomain hand the same notification to the OS instead.
--
-- One row per browser subscription. The endpoint URL is the natural key: the
-- browser reuses it across logins and re-subscribes with fresh keys when it
-- rotates them, so an upsert on endpoint keeps the table free of duplicates
-- without a client-side subscription id.
--
-- username is a plain string, never a foreign key. It is the notification
-- recipient's username (notification_recipient.seller_username), which is how
-- fan-out picks the browsers that should hear about a given notification; a
-- subscription outliving its account is harmless because nothing matches it.
--
-- Mirrors chat-app's chat_push_subscription on purpose. The two tables are NOT
-- shared: each service owns its own schema and fans out independently, while
-- both sign with the same VAPID pair so the browser's single subscription is
-- accepted by either sender.
CREATE TABLE push_subscription (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  username     VARCHAR(100)  NOT NULL,
  endpoint     VARCHAR(512)  NOT NULL,
  p256dh       VARCHAR(120)  NOT NULL,
  auth         VARCHAR(120)  NOT NULL,
  created_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  last_seen_at TIMESTAMP     NULL,
  CONSTRAINT uq_push_subscription_endpoint UNIQUE (endpoint)
);

CREATE INDEX idx_push_subscription_username ON push_subscription(username);
