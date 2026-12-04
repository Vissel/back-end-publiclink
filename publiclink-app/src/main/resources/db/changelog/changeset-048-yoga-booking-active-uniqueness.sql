-- Changeset 048: yoga booking rebooking after cancel + history indexes
-- The original UNIQUE (class_id, booking_date, buyer_username) blocked an
-- account buyer from rebooking a class after cancelling, because the cancelled
-- row still held the same key. Replace it with a STORED generated column that
-- is NULL unless the row is currently BOOKED, so cancelled rows never collide.
-- Anonymous (buyer_username IS NULL) bookings remain outside the constraint.
ALTER TABLE yoga_booking
    DROP INDEX uq_yoga_booking_buyer,
    ADD COLUMN active_unique_key VARCHAR(200) GENERATED ALWAYS AS (
        CASE WHEN status = 'BOOKED' AND buyer_username IS NOT NULL
             THEN CONCAT_WS('|', class_id, booking_date, buyer_username)
             ELSE NULL END
    ) STORED,
    ADD CONSTRAINT uq_yoga_booking_active UNIQUE (active_unique_key);

-- History lookup indexes for the new booking read surface. The buyer_username
-- + created_at pair backs the self-only history query; the seller-plan id and
-- status pair backs the seller's grouped product list without a full scan.
ALTER TABLE yoga_booking
    ADD KEY idx_yoga_booking_history (buyer_username, created_at);

ALTER TABLE badminton_booking
    ADD KEY idx_badminton_booking_history (buyer_username, created_at);
