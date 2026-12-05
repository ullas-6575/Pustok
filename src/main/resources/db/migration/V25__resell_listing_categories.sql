ALTER TABLE marketplace_resell_listings
    ADD COLUMN IF NOT EXISTS category_id BIGINT REFERENCES category(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_resell_category ON marketplace_resell_listings(category_id);
