-- Which payment plan assignment paid for each sale environment.
--
-- A plan sells "N environments at a time": the slot is held while the link
-- runs and must come back when the link ends (seller closes the sale, or the
-- scheduler expires it). Without this link used_count could only ever grow,
-- so a seller who closed a link could never open a replacement inside the
-- window they already paid for.
--
-- Null on rows created before this changeset: those keep the old
-- never-returned behaviour until they end, which is the safe direction
-- (it cannot hand out slots nobody paid for).
ALTER TABLE sale_environment
    ADD COLUMN plan_user_code VARCHAR(36) NULL;

CREATE INDEX idx_sale_env_plan_user_code ON sale_environment (plan_user_code);
