-- 1. purchase_order.payment_method was fixed to 'COD' (V5). It records the gateway chosen at checkout.
ALTER TABLE purchase_order DROP CONSTRAINT IF EXISTS purchase_order_payment_method_check;
ALTER TABLE purchase_order ADD CONSTRAINT purchase_order_payment_method_check
    CHECK (payment_method IN ('COD', 'MOCK', 'BKASH', 'NAGAD'));
UPDATE purchase_order o SET payment_method = p.gateway
FROM payment_payments p
WHERE p.order_id = o.id AND o.payment_method <> p.gateway;

-- 2. Orders placed before payments existed (V12) were cash on delivery. An order without a payment row that is past
-- PLACED cannot have had an online charge either, so it is treated the same way. A newer PLACED order without a
-- payment row is left alone: its buyer still chooses a method.
INSERT INTO payment_payments (order_id, gateway, amount, status, idempotency_key, created_at)
SELECT o.id, 'COD', o.total,
       CASE o.status WHEN 'CANCELLED' THEN 'FAILED' WHEN 'DELIVERED' THEN 'COMPLETED' ELSE 'PENDING' END,
       'backfill-' || o.id, o.created_at
FROM purchase_order o
WHERE NOT EXISTS (SELECT 1 FROM payment_payments p WHERE p.order_id = o.id)
  AND (o.status <> 'PLACED'
       OR o.created_at < (SELECT installed_on FROM flyway_schema_history WHERE version = '12' AND success));

-- 3. Existing rows follow the same rules the application now applies.
UPDATE payment_payments p SET status = 'COMPLETED', version = p.version + 1
FROM purchase_order o
WHERE o.id = p.order_id AND o.status = 'DELIVERED' AND p.gateway = 'COD' AND p.status = 'PENDING';
UPDATE payment_payments p SET status = 'FAILED', version = p.version + 1
FROM purchase_order o
WHERE o.id = p.order_id AND o.status = 'CANCELLED' AND p.status = 'PENDING';
