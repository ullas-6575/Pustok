-- 1. Optional category of a used book for sale. It selects the commission rate. Deleting a category only clears it.
ALTER TABLE marketplace_resell_listings ADD COLUMN category_id BIGINT REFERENCES category(id) ON DELETE SET NULL;
CREATE INDEX idx_resell_category ON marketplace_resell_listings(category_id);

-- 2. Commission snapshot taken at checkout for used-book order lines. Both columns are NULL for new books and for
-- orders placed before commissions existed: nothing was charged then, so nothing is backfilled.
ALTER TABLE order_item ADD COLUMN commission_rate NUMERIC(5,2);
ALTER TABLE order_item ADD COLUMN commission_amount NUMERIC(12,2);
-- The NOT NULL tests are explicit because a CHECK passes when its expression is NULL.
ALTER TABLE order_item ADD CONSTRAINT chk_order_item_commission CHECK (
    (commission_rate IS NULL AND commission_amount IS NULL)
    OR (commission_rate IS NOT NULL AND commission_amount IS NOT NULL
        AND commission_rate >= 0 AND commission_rate <= 100
        AND commission_amount >= 0 AND commission_amount <= unit_price * quantity));
