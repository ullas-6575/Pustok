-- 1. Optimistic lock for books. Checkout and cancellation increment it, so a stale seller edit cannot overwrite stock.
ALTER TABLE book ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

-- 2. A resell listing that can be sold needs a positive price. Existing rows without one cannot be bought, so they
-- are closed (not repriced) and taken out of carts. The constraint exempts CLOSED rows so this history stays valid.
DELETE FROM resell_cart_item c
USING marketplace_resell_listings r
WHERE r.id = c.listing_id AND r.listing_type = 'RESELL' AND (r.price IS NULL OR r.price <= 0);
UPDATE marketplace_resell_listings SET status = 'CLOSED'
WHERE listing_type = 'RESELL' AND (price IS NULL OR price <= 0) AND status <> 'CLOSED';
ALTER TABLE marketplace_resell_listings ADD CONSTRAINT chk_resell_positive_price
    CHECK (listing_type <> 'RESELL' OR status = 'CLOSED' OR (price IS NOT NULL AND price > 0));

-- 3. Used-book order lines from before V10 have no listing_id. Link one only when it is unambiguous: the line has no
-- book, its seller never had a seller profile (otherwise it could be a deleted new book), exactly one CLOSED resell
-- listing of that seller has the same title and price and already existed, and that listing matches no other line.
-- The 14 hour allowance covers listing timestamps, which carry no time zone. Statuses are not changed.
WITH candidates AS (
    SELECT i.id AS item_id, r.id AS listing_id
    FROM order_item i
    JOIN purchase_order o ON o.id = i.order_id
    JOIN marketplace_resell_listings r
      ON r.user_id = i.seller_id AND r.listing_type = 'RESELL' AND r.status = 'CLOSED'
     AND r.title = i.title AND r.price = i.unit_price
     AND r.created_at <= (o.created_at AT TIME ZONE 'UTC') + INTERVAL '14 hours'
    WHERE i.book_id IS NULL AND i.listing_id IS NULL AND i.quantity = 1
      AND o.created_at < (SELECT installed_on FROM flyway_schema_history WHERE version = '10' AND success)
      AND NOT EXISTS (SELECT 1 FROM seller_profile s WHERE s.id = i.seller_id)
      AND NOT EXISTS (SELECT 1 FROM order_item used WHERE used.listing_id = r.id)
), unambiguous AS (
    SELECT c.item_id, c.listing_id
    FROM candidates c
    WHERE (SELECT COUNT(*) FROM candidates x WHERE x.item_id = c.item_id) = 1
      AND (SELECT COUNT(*) FROM candidates y WHERE y.listing_id = c.listing_id) = 1
)
UPDATE order_item i SET listing_id = u.listing_id
FROM unambiguous u
WHERE i.id = u.item_id;
