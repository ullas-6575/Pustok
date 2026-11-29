ALTER TABLE marketplace_resell_listings
    ADD COLUMN category_id BIGINT REFERENCES category(id);

CREATE INDEX idx_resell_category ON marketplace_resell_listings(category_id);
