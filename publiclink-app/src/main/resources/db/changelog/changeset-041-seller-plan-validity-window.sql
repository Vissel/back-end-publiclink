-- Changeset 041: DAYS yoga packages are fixed validity windows.
--
-- A date package used to charge used_days only when a booking occurred, so an
-- inactive buyer's package never counted down. It now starts on the plan's
-- creation date and remains valid for total_days calendar days, inclusive.
-- BOOKINGS packages keep their existing per-booking quota and have no window.
--
-- Existing DAYS packages are backfilled from their original creation date so
-- the new countdown reflects how long they have actually been on sale.

ALTER TABLE seller_payment_plan
    ADD COLUMN valid_from DATE NULL,
    ADD COLUMN valid_until DATE NULL;

UPDATE seller_payment_plan
SET valid_from = COALESCE(DATE(created_at), CURRENT_DATE),
    valid_until = DATE_SUB(DATE_ADD(COALESCE(DATE(created_at), CURRENT_DATE), INTERVAL total_days DAY), INTERVAL 1 DAY),
    used_days = 0
WHERE quota_type = 'DAYS';
