-- Package-scoped campaign discounts: allow different percent per (campaign, months, package).
-- package_id NULL means the discount applies to all packages (backward compatible).

ALTER TABLE pricing_campaign_discounts
    ADD COLUMN IF NOT EXISTS package_id BIGINT;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_pricing_discount_package'
    ) THEN
        ALTER TABLE pricing_campaign_discounts
            ADD CONSTRAINT fk_pricing_discount_package
            FOREIGN KEY (package_id) REFERENCES subscription_packages (id) ON DELETE CASCADE;
    END IF;
END $$;

ALTER TABLE pricing_campaign_discounts
    DROP CONSTRAINT IF EXISTS uq_pricing_discount_campaign_months;

CREATE UNIQUE INDEX IF NOT EXISTS uq_pricing_discount_campaign_months_global
    ON pricing_campaign_discounts (campaign_id, months)
    WHERE package_id IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_pricing_discount_campaign_months_package
    ON pricing_campaign_discounts (campaign_id, months, package_id)
    WHERE package_id IS NOT NULL;

-- Hemreylik: keep existing global discounts (3->20, 6->25, 12->30),
-- add 12-month 50% for Silver/Gold/Platinum (non-Bronze). Bronze keeps global 12->30.
INSERT INTO pricing_campaign_discounts (campaign_id, months, percent, package_id)
SELECT c.id, 12, 50.00, p.id
FROM pricing_campaigns c
JOIN subscription_packages p ON p.id IN (2, 3, 4)
WHERE c.code = 'hemreyilik_2026'
ON CONFLICT (campaign_id, months, package_id) WHERE package_id IS NOT NULL
DO UPDATE SET percent = EXCLUDED.percent;

UPDATE pricing_campaigns
SET max_percent = GREATEST(COALESCE(max_percent, 0), 50),
    banner_title_az = REPLACE(COALESCE(banner_title_az,''), '30%', '50%'),
    banner_title_en = REPLACE(COALESCE(banner_title_en,''), '30%', '50%'),
    banner_title_ru = REPLACE(COALESCE(banner_title_ru,''), '30%', '50%'),
    push_body_az = REPLACE(COALESCE(push_body_az,''), '30%', '50%'),
    push_body_en = REPLACE(COALESCE(push_body_en,''), '30%', '50%'),
    push_body_ru = REPLACE(COALESCE(push_body_ru,''), '30%', '50%'),
    push_last12h_body_az = REPLACE(COALESCE(push_last12h_body_az,''), '30%', '50%'),
    push_last12h_body_en = REPLACE(COALESCE(push_last12h_body_en,''), '30%', '50%'),
    push_last12h_body_ru = REPLACE(COALESCE(push_last12h_body_ru,''), '30%', '50%'),
    updated_at = now()
WHERE code = 'hemreyilik_2026';
