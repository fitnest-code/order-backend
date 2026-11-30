-- Per-locale banner and story image URLs for pricing campaigns (AZ/EN/RU).
-- Falls back to banner_image_url / story_image_url when a locale column is null.

ALTER TABLE pricing_campaigns
    ADD COLUMN IF NOT EXISTS banner_image_url_az TEXT,
    ADD COLUMN IF NOT EXISTS banner_image_url_en TEXT,
    ADD COLUMN IF NOT EXISTS banner_image_url_ru TEXT,
    ADD COLUMN IF NOT EXISTS story_image_url_az TEXT,
    ADD COLUMN IF NOT EXISTS story_image_url_en TEXT,
    ADD COLUMN IF NOT EXISTS story_image_url_ru TEXT;

UPDATE pricing_campaigns
SET banner_image_url    = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/583734514',
    banner_image_url_az = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/583734514',
    banner_image_url_en = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/724627176',
    banner_image_url_ru = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/1079630365',
    story_image_url     = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/1830738116',
    story_image_url_az  = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/1830738116',
    story_image_url_en  = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/800516527',
    story_image_url_ru  = 'https://api.fitnest.az/api/v2/me/plan-campaigns/images/22439323'
WHERE code = 'hemreyilik_2026';
