-- Pricing campaign type was named after the first campaign (Black Friday); make it generic.
-- Code now only treats type SEASONAL_SALE as a running campaign. Flyway may be skipped on some envs — run manually there.
UPDATE pricing_campaigns SET type = 'SEASONAL_SALE' WHERE type = 'BLACK_FRIDAY';
ALTER TABLE pricing_campaigns ALTER COLUMN type SET DEFAULT 'SEASONAL_SALE';
