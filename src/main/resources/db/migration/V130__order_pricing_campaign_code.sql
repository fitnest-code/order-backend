-- Campaign code snapshot for orders (e.g. yeni_il_2027), alongside the existing
-- pricing_campaign_id / pricing_discount_percent / pricing_discount_amount columns.
ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS pricing_campaign_code VARCHAR(64);

CREATE INDEX IF NOT EXISTS idx_orders_pricing_campaign_code
    ON orders (pricing_campaign_code, created_at);
