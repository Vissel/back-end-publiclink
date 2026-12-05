-- Changeset 051: payment plan visibility switch
-- The admin already controls whether a plan is usable through plan_state; this
-- adds the separate display decision: a hidden entry disappears from the plan
-- listings for everyone while still behaving exactly as before, so an order
-- opened against it keeps completing. Default 0 keeps every existing entry
-- visible, which is how the catalog has always rendered.
-- The column is named is_hidden because HIDDEN is a keyword in some MySQL
-- families, and Hibernate writes the mapping unquoted.
ALTER TABLE payment_plan
    ADD COLUMN is_hidden TINYINT(1) NOT NULL DEFAULT 0;
