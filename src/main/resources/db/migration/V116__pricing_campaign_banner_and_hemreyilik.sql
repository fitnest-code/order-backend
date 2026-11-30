-- Homepage/story CMS fields for pricing campaigns (Həmrəylik and future seasonal sales).
-- Mobile reads these from GET /api/v2/campaigns/active; admin edits without a code deploy.
-- Flyway may be skipped on some envs — apply the same ALTERs/INSERTs manually if needed.

ALTER TABLE pricing_campaigns
    ADD COLUMN IF NOT EXISTS name_az VARCHAR(255),
    ADD COLUMN IF NOT EXISTS name_en VARCHAR(255),
    ADD COLUMN IF NOT EXISTS name_ru VARCHAR(255),
    ADD COLUMN IF NOT EXISTS banner_title_az VARCHAR(255),
    ADD COLUMN IF NOT EXISTS banner_title_en VARCHAR(255),
    ADD COLUMN IF NOT EXISTS banner_title_ru VARCHAR(255),
    ADD COLUMN IF NOT EXISTS banner_image_url TEXT,
    ADD COLUMN IF NOT EXISTS banner_image_url_dark TEXT,
    ADD COLUMN IF NOT EXISTS story_image_url TEXT;

-- Backfill BF display names so admin/list is not blank.
UPDATE pricing_campaigns
SET name_az = COALESCE(name_az, 'Qara Cümə'),
    name_en = COALESCE(name_en, 'Black Friday'),
    name_ru = COALESCE(name_ru, 'Чёрная пятница'),
    banner_title_az = COALESCE(banner_title_az, 'Qara Cümə — 30%-dək endirim'),
    banner_title_en = COALESCE(banner_title_en, 'Black Friday — up to 30% off'),
    banner_title_ru = COALESCE(banner_title_ru, 'Чёрная пятница — скидки до 30%')
WHERE code = 'bf_2026';

-- Həmrəylik Dec 2026: same discount rails as BF (type BLACK_FRIDAY), DISABLED until ops activate.
-- Explicit created_at/updated_at: some envs use Hibernate-created tables without column defaults.
INSERT INTO pricing_campaigns (id, code, type, status, starts_at, ends_at, max_percent,
    name_az, name_en, name_ru,
    banner_title_az, banner_title_en, banner_title_ru,
    push_title_az, push_title_ru, push_title_en,
    push_body_az, push_body_ru, push_body_en,
    push_last12h_title_az, push_last12h_title_ru, push_last12h_title_en,
    push_last12h_body_az, push_last12h_body_ru, push_last12h_body_en,
    created_at, updated_at)
VALUES (gen_random_uuid(), 'hemreyilik_2026', 'BLACK_FRIDAY', 'DISABLED',
    TIMESTAMPTZ '2026-12-01 00:00:00+04', TIMESTAMPTZ '2026-12-31 23:59:59+04', 30,
    'Həmrəylik kampaniyası', 'Solidarity campaign', 'Кампания солидарности',
    'Həmrəylik — 30%-dək endirim', 'Solidarity — up to 30% off', 'Солидарность — скидки до 30%',
    'Həmrəylik kampaniyası başladı',
    'Кампания солидарности началась',
    'Solidarity campaign has started',
    '3, 6 və 12 aylıq abunəliklərdə 30%-dək endirim. 31 dekabr 23:59-a qədər keçərlidir.',
    'Скидки до 30% на абонементы на 3, 6 и 12 месяцев. Действует до 31 декабря 23:59.',
    'Up to 30% off on 3, 6 and 12 month memberships. Valid until 31 December 23:59.',
    'Son 12 saat',
    'Последние 12 часов',
    'Last 12 hours',
    '30%-dək endirim bu gecə 23:59-da bitir.',
    'Скидка до 30% заканчивается сегодня в 23:59.',
    'Up to 30% off ends tonight at 23:59.',
    now(), now())
ON CONFLICT (code) DO NOTHING;

INSERT INTO pricing_campaign_discounts (campaign_id, months, percent)
SELECT c.id, d.months, d.percent
FROM pricing_campaigns c
CROSS JOIN (VALUES (3, 20.00), (6, 25.00), (12, 30.00)) AS d (months, percent)
WHERE c.code = 'hemreyilik_2026'
ON CONFLICT (campaign_id, months) DO NOTHING;

INSERT INTO pricing_campaign_landing_i18n
    (campaign_id, locale, title, headline, subtitle, option_label_template, cta_title, terms_json, created_at, updated_at)
SELECT c.id, v.locale, v.title, v.headline, v.subtitle, v.option_label_template, v.cta_title, v.terms_json, now(), now()
FROM pricing_campaigns c
CROSS JOIN (VALUES
    ('az',
     'Həmrəylik',
     '{maxPercent}%-dək endirim!',
     '3, 6 və 12 aylıq abunəlikləri Həmrəylik qiyməti ilə al.',
     '{months} aylıq al - {percent} % endirim',
     'Planını seç',
     '["Kampaniya {startsAt}–{endsAt} ({endsAt} {endsAtTime}, Bakı vaxtı) keçərlidir.",
       "1 aylıq abunəlik kampaniyaya daxil deyil.",
       "Hər istifadəçi 1 dəfə yararlana bilər.",
       "FitCoin endirimli məbləğə tətbiq olunur.",
       "Endirim ödəniş zamanı avtomatik tətbiq olunur."]'),
    ('en',
     'Solidarity',
     'Up to {maxPercent}% off!',
     'Get 3, 6 and 12 month memberships at the Solidarity price.',
     'Get {months} months - {percent} % off',
     'Choose your plan',
     '["Campaign is valid {startsAt}–{endsAt} ({endsAt} {endsAtTime}, Baku time).",
       "1-month subscriptions are not included.",
       "Each user can use the offer once.",
       "FitCoin is applied to the discounted amount.",
       "The discount is applied automatically at payment."]'),
    ('ru',
     'Солидарность',
     'Скидки до {maxPercent}%!',
     'Приобретайте абонементы на 3, 6 и 12 месяцев по цене кампании солидарности.',
     'Купить на {months} мес. - скидка {percent} %',
     'Выбрать план',
     '["Акция действует {startsAt}–{endsAt} ({endsAt} {endsAtTime}, время Баку).",
       "Месячная подписка в акцию не входит.",
       "Каждый пользователь может воспользоваться один раз.",
       "FitCoin применяется к сумме со скидкой.",
       "Скидка применяется автоматически при оплате."]')
) AS v (locale, title, headline, subtitle, option_label_template, cta_title, terms_json)
WHERE c.code = 'hemreyilik_2026'
ON CONFLICT (campaign_id, locale) DO NOTHING;
