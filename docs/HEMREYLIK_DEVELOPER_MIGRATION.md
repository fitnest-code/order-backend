# Həmrəylik (Dec 2026) — developer migration guide

Seasonal pricing reuse of the Black Friday `pricingcampaign` module, plus admin-editable banners/landing.

> [!IMPORTANT]
> **✅ PRODUCTION COMPLETE** — `hemreyilik_2026` is ACTIVE on `api.fitnest.az`, window `2026-12-01T00:00:00+04:00` → `2026-12-31T23:59:59+04:00`. BF ends automatically at midnight Baku time.

---

## What changed

| Layer | Change |
|-------|--------|
| DB | `V116` + `V117` — banner/name/story columns + per-locale `_az`/`_en`/`_ru` image URL columns on `pricing_campaigns`; seed `hemreyilik_2026` (ACTIVE, 1–31 Dec 2026 Baku, 3→20% / 6→25% / 12→30%) + landing i18n (AZ/EN/RU) |
| Mobile API | `GET /api/v2/campaigns/active` returns `name`, `bannerTitle`, **`bannerImageUrl`**, **`storyImageUrl`** already resolved to the user's language. **Mobile just uses the URL as-is — no locale branching needed.** |
| Admin API | Create/update accept `bannerImageUrls` and `storyImageUrls` as `{ az, en, ru }` objects; `GET/PUT /api/v2/admin/pricing-campaigns/{id}/landing` for landing copy |
| Checkout | Unchanged rails — same base → campaign% → FitCoin math |
| Duplicate guard | All 4 checkout endpoints (v1–v4) now reject purchase when user already has ACTIVE/FROZEN subscription (HTTP 409 `error.active_subscription_exists`). Exception: BF/Həmrəylik `nextPurchaseOffer` queuing still allowed. |

Campaign `type` is `SEASONAL_SALE` (renamed from `BLACK_FRIDAY` in V118). It is a generic category, not the campaign identity — use `code` / `name`. Mobile does not read it.

---

## How localized banner/story images work (key design)

The backend stores **per-locale image URL columns** (`banner_image_url_az`, `banner_image_url_en`, `banner_image_url_ru`, same for `story_image_url_*`). `PricingCampaignService.toDto()` picks the right one using the same `pickLocalized(language, az, ru, en)` helper used for `name` and `bannerTitle`.

**Resolution order** for `bannerImageUrl` / `storyImageUrl` in the API response:
1. Per-locale column for the request language (`az` / `en` / `ru`)
2. Fallback: AZ locale column
3. Fallback: any non-null locale column
4. Fallback: global `banner_image_url` / `story_image_url`

**Mobile does not need to branch on locale.** The gateway already injects `Accept-Language` from the user's profile. The API returns the correct URL.

```
GET /api/v2/campaigns/active
Accept-Language: ru   →  bannerImageUrl = RU banner image URL
Accept-Language: en   →  bannerImageUrl = EN banner image URL
Accept-Language: az   →  bannerImageUrl = AZ banner image URL
```

---

## Mobile integration (iOS / Android)

**What to change in the app:**

1. On `GET /api/v2/campaigns/active`, read `bannerImageUrl` and `storyImageUrl` — these are already locale-correct for the current user. Load the remote image; fall back to bundled BF art when the URL is `null`.
2. Read `name` for the story/landing title (e.g. "Həmrəylik kampaniyası") instead of hardcoding "Black Friday".
3. Read `bannerTitle` for the homepage banner text overlay.
4. `type` is `"SEASONAL_SALE"` (was `"BLACK_FRIDAY"` before V118) — do **not** gate discount logic on `type`, name or code; a non-null response means a campaign is running.
5. For the success screen: use `savedAmount` from checkout response with a locale string keyed on campaign `code` (`hemreyilik_2026`) or use `name` from the API.

No mandatory app store release for pricing. Banner/story art stays BF-bundled until the app reads `bannerImageUrl`.

---

## API response example

```json
// GET /api/v2/campaigns/active  (Accept-Language: az)
{
  "id": "945f75e5-7a2f-46c5-a509-1fda27dfa707",
  "code": "hemreyilik_2026",
  "type": "SEASONAL_SALE",
  "startsAt": "2026-12-01T00:00:00+04:00",
  "endsAt": "2026-12-31T23:59:59+04:00",
  "maxPercent": 30,
  "discounts": [
    { "months": 3, "percent": 20 },
    { "months": 6, "percent": 25 },
    { "months": 12, "percent": 30 }
  ],
  "name": "Həmrəylik kampaniyası",
  "bannerTitle": "Həmrəylik — 30%-dək endirim",
  "bannerImageUrl": "https://api.fitnest.az/api/v2/me/plan-campaigns/images/583734514",
  "bannerImageUrlDark": null,
  "storyImageUrl": "https://api.fitnest.az/api/v2/me/plan-campaigns/images/1830738116",
  "eligible": true,
  "usedByUser": false,
  "showCountdown": true
}
```

> [!NOTE]
> `bannerImageUrl` and `storyImageUrl` above are for `az`. EN and RU users get different image URLs automatically.

---

## Prod image URLs (`hemreyilik_2026`)

> [!WARNING]
> These images require a valid Bearer token to load (served by `/api/v2/me/plan-campaigns/images/{fsId}`).

| Locale | Homepage Banner (`bannerImageUrl`) | Story (`storyImageUrl`) |
|--------|------------------------------------|-------------------------|
| `az` | `.../images/583734514` | `.../images/1830738116` |
| `en` | `.../images/724627176` | `.../images/800516527` |
| `ru` | `.../images/1079630365` | `.../images/22439323` |

Base: `https://api.fitnest.az/api/v2/me/plan-campaigns/images/`

---

## Admin API — uploading & setting per-locale images

**Step 1 — Upload image file:**
```
POST /api/v2/admin/plan-campaigns/images   (multipart/form-data, file=<image>)
→ { "url": "https://api.fitnest.az/api/v2/me/plan-campaigns/images/{fsId}", "fsId": "…" }
```

**Step 2 — Set on the campaign:**
```
PUT /api/v2/admin/pricing-campaigns/{id}
{
  "bannerImageUrls": { "az": "url_az", "en": "url_en", "ru": "url_ru" },
  "storyImageUrls":  { "az": "url_az", "en": "url_en", "ru": "url_ru" }
}
```

**Landing copy:**
- `GET /api/v2/admin/pricing-campaigns/{id}/landing`
- `PUT /api/v2/admin/pricing-campaigns/{id}/landing` — body: `[{ locale, title, headline, subtitle, optionLabelTemplate, ctaTitle, terms[] }]`

Placeholders in landing templates (rendered server-side): `{maxPercent}`, `{months}`, `{percent}`, `{startsAt}`, `{endsAt}`, `{endsAtTime}`.

---

## Production state (as of 2026-11-30)

| Item | Status |
|------|--------|
| `production` branch merged | ✅ commit `9b2c6e0` |
| Pod image | ✅ `production-9b2c6e0` running |
| `hemreyilik_2026` ACTIVE on prod | ✅ starts `2026-12-01T00:00:00+04:00` |
| `bf_2026` ends | ✅ auto-expires `2026-11-30T23:59:59+04:00` |
| Landing copy (AZ/EN/RU) | ✅ set via admin API |
| Banner images (AZ/EN/RU) | ✅ uploaded; applied after V117 migration (pod restart triggered) |
| Duplicate subscription guard | ✅ all v1–v4 checkout endpoints |

---

## Business rules (Həmrəylik)

- Window: 1 Dec 2026 00:00 – 31 Dec 2026 23:59 Asia/Baku (UTC+4)
- 3/6/12 months only (not 1 month); all packages (Bronze/Silver/Gold/Platinum)
- Discount applied to **list** price (`priceStandard`), not on top of `priceDiscounted`
- One redemption per user; refund resets the redemption so user can redeem again
- FitCoin applied after campaign discount (campaign first, then FitCoin)
- No Bakcell promo merge required

---

## Related docs

- [BLACK_FRIDAY_BACKEND_IMPLEMENTATION.md](./BLACK_FRIDAY_BACKEND_IMPLEMENTATION.md) — original pricing rails
- [Black_Friday_Mobile_API_Integration.md](./Black_Friday_Mobile_API_Integration.md) — mobile integration
- [Black_Friday_Landing_Screen_API.md](./Black_Friday_Landing_Screen_API.md) — landing payload
