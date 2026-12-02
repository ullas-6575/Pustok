-- When the expiry window of an unpaid online order started: its latest payment attempt, or its creation. Rows that
-- already exist start at the moment this migration runs, so an upgrade never cancels an order, including a legacy
-- pending bKash or Nagad one, for time that passed before the upgrade.
ALTER TABLE purchase_order ADD COLUMN payment_window_started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;
