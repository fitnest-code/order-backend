# Həmrəylik (Dec 2026) — developer migration guide

Seasonal pricing reuse of the Black Friday `pricingcampaign` module, plus admin-editable banners/landing.

**Scope shipped to `development` first.** Production DB/schema and `production` branch are intentionally not updated until ops activates Həmrəylik after BF ends.

## What changed

| Layer | Change |
|-------|--------|
| DB | `V116__pricing_campaign_banner_and_hemreyilik.sql` — banner/name/story columns on `pricing_campaigns`; seed `hemreyilik_2026` (`DISABLED`, 1–31 Dec 2026 Baku, 3→20 / 6→25 / 12→30) + landing i18n |
| Mobile API | `GET /api/v2/campaigns/active` now also returns localized `name`, `bannerTitle`, `bannerImageUrl`, `bannerImageUrlDark`, `storyImageUrl` |
| Admin API | Create/update accept name + banner fields; `GET/PUT /api/v2/admin/pricing-campaigns/{id}/landing` |
| Admin UI | Campaign → Qiymət kampaniyası: banner/story URLs (+ upload), landing AZ/EN/RU editor |
| Checkout | Unchanged rails — same base → campaign % → FitCoin math |

Campaign `type` stays `BLACK_FRIDAY` so existing mobile discount/checkout gates keep working without an app release. Visuals stay BF-bundled until apps read the new URL fields.

## DEV setup (already applied when this ships)

1. Apply `V116` SQL on **DEV** `order_db` (Flyway often skipped — run manually).
2. Align `bf_2026` on DEV with **PROD** values (dates, `max_percent`, tier %, push, landing) so side-by-side testing matches live BF.
3. Keep `hemreyilik_2026` as `DISABLED` until BF window ends; activate from admin on Dec 1.

Do **not** run V116 on PROD until the production cutover checklist below.

## Mobile migration (iOS / Android)

Current apps hardcode BF banner/story assets and often gate on `type == "BLACK_FRIDAY"`.

Recommended follow-up:

1. Prefer API CMS when present:
   - `bannerImageUrl` / `bannerImageUrlDark` / `storyImageUrl` → load remote image
   - `bannerTitle` / `name` → homepage / story chrome
   - Fall back to bundled BF assets when URLs are null/empty
2. Keep using `/api/v2/campaigns/active` and `/active/landing` (same contracts; additive fields only).
3. Success copy: use checkout `savedAmount` with campaign-agnostic string (“Həmrəylik endirimi ilə …” can stay client-localized by `code`, or use `name` from API).
4. Deeplinks/push: prefer campaign `code` (`hemreyilik_2026`) over hardcoding `black-friday` when adding new push routes.

No mandatory app store release is required for **pricing** to work on Həmrəylik (same type + discounts). Banner art will look like BF until the CMS fields are consumed.

## Admin / ops cutover (PROD later)

1. Merge/push `order-backend` + `admin-frontend` to `production`.
2. Apply `V116` (or equivalent ALTERs + seed) on PROD `order_db` via Azure VM / ops SQL — Flyway may not run.
3. Confirm only one `ACTIVE` campaign in the window (overlap activate is rejected).
4. End/disable `bf_2026` after 30 Nov 23:59 Baku (or leave `ENDED` by date filter).
5. Set Həmrəylik banner/story images in admin; tweak landing AZ/EN/RU if needed.
6. `Activate` `hemreyilik_2026` for 1–31 Dec 2026.
7. Smoke: `/api/v2/campaigns/active` → code `hemreyilik_2026`, tiers 20/25/30; checkout preview matches; redeemed user gets no campaign prices.

## API field reference (active campaign)

```json
{
  "id": "…",
  "code": "hemreyilik_2026",
  "type": "BLACK_FRIDAY",
  "maxPercent": 30,
  "discounts": [
    { "months": 3, "percent": 20 },
    { "months": 6, "percent": 25 },
    { "months": 12, "percent": 30 }
  ],
  "name": "Həmrəylik kampaniyası",
  "bannerTitle": "Həmrəylik — 30%-dək endirim",
  "bannerImageUrl": "https://…",
  "bannerImageUrlDark": "https://…",
  "storyImageUrl": "https://…",
  "eligible": true,
  "usedByUser": false,
  "showCountdown": true
}
```

Locale for `name` / `bannerTitle` comes from `Accept-Language` / `?lang` (az|en|ru).

## Admin landing API

- `GET /api/v2/admin/pricing-campaigns/{id}/landing`
- `PUT /api/v2/admin/pricing-campaigns/{id}/landing` — body: array of `{ locale, title, headline, subtitle, optionLabelTemplate, ctaTitle, terms[] }`

Placeholders in landing templates (rendered server-side): `{maxPercent}`, `{months}`, `{percent}`, `{startsAt}`, `{endsAt}`, `{endsAtTime}`.

## Related docs (monorepo `/docs`)

- `docs/BLACK_FRIDAY_BACKEND_IMPLEMENTATION.md` — original pricing rails
- `docs/Black_Friday_Mobile_API_Integration.md` — mobile integration
- `docs/Black_Friday_Landing_Screen_API.md` — landing payload
- Also mirrored at repo root `docs/HEMREYLIK_DEVELOPER_MIGRATION.md`

## Business rules (Həmrəylik)

- Window: 1 Dec 2026 00:00 – 31 Dec 2026 23:59 Asia/Baku
- 3/6/12 months only (not 1 month); all packages
- Discount from **list** price, not on top of other duration markdowns
- One redemption per user; FitCoin after campaign discount
- No Bakcell merge required
