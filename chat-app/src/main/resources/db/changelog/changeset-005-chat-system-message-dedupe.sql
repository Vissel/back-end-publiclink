-- Deduplication key for system messages produced by another service.
--
-- publiclink-app appends a "chat" copy of a news moderation ask. Its own retry
-- may call chat-app twice after an ambiguous failure, and the poster must not
-- see the same warning twice. A nullable column with a unique index is the
-- durable answer: existing rows keep NULL (many NULLs are allowed under a unique
-- index in both MySQL and H2), and only the new callers ever set it.

ALTER TABLE chat_message ADD COLUMN source_event_id VARCHAR(80) NULL;

CREATE UNIQUE INDEX uq_chat_message_source_event ON chat_message(source_event_id);
