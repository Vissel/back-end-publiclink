-- Changeset 046: order buyer identity
-- Standard orders previously recorded only buyerName, so a signed-in buyer's
-- own purchase history could not be resolved by username. The column is
-- nullable: owner-entered walk-ins and legacy rows stay NULL, and only new
-- authenticated non-owner purchases populate it. Never backfill by name --
-- a matching display name is not proof of identity.
ALTER TABLE `order`
    ADD COLUMN buyer_username VARCHAR(50) DEFAULT NULL,
    ADD KEY idx_order_buyer_username (buyer_username, ordered_at);
