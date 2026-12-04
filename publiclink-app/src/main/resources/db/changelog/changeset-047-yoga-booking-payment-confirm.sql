-- Changeset 047: yoga booking payment confirmation
-- A guest PAYG booking gets a single-use, expiring capability so the buyer can
-- self-report a bank transfer without holding an account. The raw credential is
-- returned only during creation and never persisted; only its SHA-256 hash is
-- stored, so a leaked row cannot be replayed. paid_confirmed_at/by record the
-- source and time of the flip so a buyer-reported payment is distinguishable
-- from a seller correction.
ALTER TABLE yoga_booking
    ADD COLUMN payment_confirm_hash VARCHAR(64) DEFAULT NULL,
    ADD COLUMN payment_confirm_expires_at TIMESTAMP NULL DEFAULT NULL,
    ADD COLUMN payment_confirm_consumed_at TIMESTAMP NULL DEFAULT NULL,
    ADD COLUMN paid_confirmed_at TIMESTAMP NULL DEFAULT NULL,
    ADD COLUMN paid_confirmed_by VARCHAR(64) DEFAULT NULL;
