# Pricing Campaign (Yeni il 2027) — Mobile / Web Frontend İntegrasiya Sənədi

> Mənbə: bu sənəd `order-backend` real source code-una əsaslanır (controller, DTO, service). Endpoint/field uydurulmayıb. Kodda birbaşa təsdiqlənməyən məqamlar “Qeyd” kimi göstərilib.

## 1. Ümumi məlumat

### Yeni il 2027 pricing campaign nədir?
- `PricingCampaignService` aktiv kampaniyanı `status=ACTIVE` və `PricingMath.isActiveAt(...)` (kampaniya pəncərəsi) üzrə seçir; eyni anda bir neçə aktiv varsa `startsAt` ən son olan götürülür (`findActiveCampaign`).
- Kampaniya public DTO-su `ActivePricingCampaignDto` ilə verilir: `id, code, type, startsAt, endsAt, maxPercent, discounts, eligible, usedByUser, showCountdown, nextPurchaseOffer, name, bannerTitle, bannerImageUrl, bannerImageUrlDark, storyImageUrl`.
- Landing DTO-su `CampaignLandingDto` ilə verilir (localized, hazır bind edilə bilən mətnlər).

### Campaign pricing necə işləyir?
- Qiymət hesablaması backend-də `PricingCheckoutService.quote(...)` və `PricingCampaignService` tərəfindən aparılır.
- Baza qiymət həmişə `priceStandard`-dır (`PricingDto.listPrice` = list price, `PriceResolver.listPrice(option)`). `priceDiscounted` kampaniya pricing-i üçün baza kimi istifadə olunmur.
- Kampaniya tətbiq olunduqda: `finalPrice` kampaniya endirimli qiymətdir, `savedAmount = listPrice - finalPrice`, `discountPercent` derive edilir.
- FitCoin yalnız istifadəçi `useFitCoin=true` göndərdikdə və checkout quote-da kampaniya endirimindən SONRA tətbiq olunur (`total = finalPrice - fitCoin.usedAmount`, 0-dan aşağı düşmür).

### Mobile və Web üçün əsas qaydalar
- Frontend yekun ödəniləcək məbləği özünün hesablamasına etibar etməməlidir; backend `preview.total` və create cavabındakı `amount` əsasdır.
- Checkout yaratmadan əvvəl preview çağırın və preview-dan gələn `total` dəyərini `expectedFinalAmount` kimi göndərin.
- `expectedFinalAmount` backend hesabı ilə üst-üstə düşməzsə checkout `409 error.price_changed` verir.
- BNPL/installment axınında FitCoin tətbiq edilmir (server tərəfində məcburidir; payment-backend BNPL initiate-də `useCoins=false`).

## 2. Business Logic

### Campaign aktivliyi və tarix aralığı
- Aktivlik: kampaniya DB-də `ACTIVE` olmalı və cari vaxt kampaniya pəncərəsində olmalıdır (`findActiveCampaign`, `PricingMath.isActiveAt`).
- `isCampaignWindowActive(campaign, now)` kampaniya `startsAt/endsAt` pəncərəsini yoxlayır (service helper).
- Kampaniya discount pəncərəsi option səviyyəsində ayrıca yoxlanır: `isCampaignDiscountActive(option, now)` yalnız `campaignPriceDiscounted`, `discountStartAt`, `discountEndAt` dolu olduqda və `now` həmin intervalda olduqda `true` olur.

### Campaign pricing hesablanması
- `computePricing(PackageOption option, PricingCampaign campaign, Long userId)`:
  - Əgər kampaniya `yeni_il_2027`-dirsə: `resolveDiscountedPrice(...)` ilə uyğun discounted price tapılır; `derivePercent(base, discounted)` ilə faiz hesablanır; tətbiq olunarsa `finalPrice=round2(discounted)`, `campaignApplied=true`, `campaignId` doldurulur.
  - `yeni_il_2027` deyilsə: mövcud tier/package-months əsaslı `computePricing(list, months, campaign, packageId)` qaydasına düşür.
- `derivePercent`: `round((base - discounted) / base * 100)`, `HALF_UP`, scale 0. Base/discounted etibarsız olduqda `null`.
- `resolveDiscountedPrice` şərtləri (hamısı birlikdə): option/campaign var; `isPriceDerivedCampaign(campaign)`; kampaniya pəncərəsi aktivdir; user eligible-dir; option `durationMonths != 1`; option discount window aktivdir; `base > 0`, `discounted > 0`, `discounted < base`.

### PRICE_DERIVED type və legacy `yeni_il_2027` code uyğunluğu
- Backend constants/helpers (`PricingCampaignService`): `YENI_IL_2027_CODE = "yeni_il_2027"`, `PRICE_DERIVED_TYPE = "PRICE_DERIVED"`.
- `isPriceDerivedCampaign(campaign)` = type `PRICE_DERIVED` və ya code `yeni_il_2027`.
- `isPriceDerivedCampaign(code, type)` eyni qaydanı static olaraq verir.
- Admin create/update (`PricingCampaignAdminService`) price-derived yoxlamasında `isPriceDerivedCampaign(code, type)` istifadə edir (type-aware).
- Amma Yeni il-ə xas qaydalar `isYeniIlCampaign(code)` (code-only) ilə qalır: eligibility by subscription end, `usedByUser=false`, `nextPurchaseOffer=false`, `showCountdown` üçün last-7-days+eligible, landing/active davranışı.
- **Qeyd (vacib):** option-level `campaignPriceDiscounted` ilə real checkout hesabı hazırkı kodda `isYeniIlCampaign(campaign)` branch-ində tətbiq olunur. Yeni `PRICE_DERIVED` type əlavə olunub, amma code `yeni_il_2027` olmayan kampaniya üçün eyni Yeni il eligibility/checkout price-derived branch-i avtomatik aktiv olmaya bilər; bu, mövcud davranışı qorumaq üçündür.

### Subscription eligibility qaydaları (Yeni il 2027)
- `isEligibleForCampaign` Yeni il üçün: `userId != null` və `isEligibleBySubscriptionEnd(userId)==true`.
- `isEligibleBySubscriptionEnd`: istifadəçinin ACTIVE/FROZEN subscription-ları arasında effektiv bitmə tarixi `31.01.2027 23:59:59 +04:00` (Baku) vaxtından sonra olan heç bir subscription yoxdursa eligible-dir.
- Aktiv/frozen subscription yoxdursa və ya bitibsə/bitmə tarixi cutoff-dan sonra deyilsə => eligible.
- FROZEN üçün effektiv bitmə: aktiv freeze (`SubscriptionFreeze`, status ACTIVE) varsa `expiryBefore + requestedDays` (və ya mövcud fallback sahələri) nəzərə alınır; əks halda `subscription.endAt`.
- BAKCELL20 grant qaydası Yeni il branch-ində tətbiq olunmur; non-Yeni-il kampaniyada `PricingMath.isEligible(hasBakcell20Grant(userId))` istifadə olunur.

### Campaign pricing və adi pricing arasındakı fərq
- Adi: `campaignApplied=false`, `finalPrice=listPrice`, `discountPercent=0`, `savedAmount=0`, `campaignId=null`.
- Kampaniya tətbiq olunanda: `campaignApplied=true`, `finalPrice<listPrice` (price-derived), `discountPercent` derive edilir, `savedAmount` hesablanır, `campaignId` doldurulur.
- Checkout create zamanı order snapshot-a kampaniya tətbiq olunubsa `pricingCampaignId/code/discountPercent/discountAmount` yazılır.

### FitCoin qaydaları
- Preview: `useFitCoin=true` olduqda wallet balansına görə `fitCoin.used/usedCoins/usedAmount` hesablanır; `useFitCoin=false` olduqda `unusedFitCoin(userId)` çağırılır və balans göstərilir (`used=false`, `usedAmount=0`), total dəyişmir.
- FitCoin kampaniya endirimindən sonra çıxılır: `total = pricing.finalPrice() - fitCoin.usedAmount()` (min 0).
- Tam FitCoin ilə sıfır/neqativ məbləğ checkout create-də qəbul olunmur: `payable <= 0` => `error.price_changed` (BadRequest).
- Payment gRPC request-ə `coinsUsed` yalnız real istifadə olduqda göndərilir.

### BNPL/installment ödənişlərində FitCoin
- Order-backend checkout FitCoin-i ümumi quote mexanizmi ilə hesablayır; amma BNPL provider-lərdə (ABB/Birbank/Tamkart, BOB/Bolkart, Kapital Taksit) real ödəniş initiation payment-backend servislərindədir.
- Payment-backend `BnplIntegrationService.initiate` (ABB BNPL) üçün FitCoin server tərəfində həmişə söndürülür: `useCoins=false` (kampaniya olsa da, olmasa da). Komment: “FitCoin is never applied to partial-payment (installment/BNPL) rails...”.
- Promo/kupon installment üçün bloklanır: installment + promo olduqda `BNPL_PROMO_NOT_SUPPORTED`.
- Kapital “Böl ödə” axınında da FitCoin yoxdur (Kapital initiator-da coin input yoxdur; əvvəlki audit qeydi).

### Promo və campaign mexanizmləri
- Promo kodu və pricing campaign ayrı mexanizmlərdir. Checkout V2-V5 request-lərində promo sahəsi yoxdur.
- BNPL initiate request-də promo sahəsi (`promoDiscountAmount`) mövcuddur, amma installment üçün promo qəbul edilmir (`BNPL_PROMO_NOT_SUPPORTED`).
- Pricing campaign endirimi backend tərəfindən paket/option qiymətindən çıxarılır; promo redemption axını bu checkout controller-lərində deyil.

## 3. API Documentation

### Ümumi auth və header-lər
- `UserContext` istifadə edən endpoint-lər authenticated istifadəçi gözləyir. `X-User-Id` header-i varsa numeric dəyər götürülür (`UserContext.getCurrentUserId`).
- `/api/v2/me/subscription-home-state` user yoxdursa `UnauthorizedException("error.unauthorized")` atır.
- Locale: `UserContext.getCurrentLanguage()` `Accept-Language` və ya `lang` query-dən götürür, default `az`, dəstəklənən `az|en|ru`.

### 3.1 Aktiv kampaniya
- **Method/Path:** `GET /api/v2/campaigns/active`
- **Auth:** UserContext oxunur (eligible/usedByUser hesabı üçün user varsa istifadə olunur). Public/open davranışı security konfiqurasiyasından asılı ola bilər — kodda explicit auth guard yoxdur, ancaq user context optionaldır.
- **Request:** body yoxdur. Locale: `Accept-Language` və ya `?lang=`.
- **Response 200:** `ActivePricingCampaignDto` və ya `null` (body boş; “no active campaign”).
- **Response fields (`ActivePricingCampaignDto`):** `id(UUID)`, `code(String)`, `type(String)` (`BLACK_FRIDAY` for the Yeni il 2027 code campaign), `startsAt(OffsetDateTime)`, `endsAt(OffsetDateTime)`, `maxPercent(Integer)`, `discounts(List<PricingDiscountDto>)` (`months`, `percent`, `packageId`; one row per discounted duration, e.g. 3/6/12 with the max percent per duration), `eligible(boolean)`, `usedByUser(boolean)`, `showCountdown(boolean)`, `nextPurchaseOffer(NextPurchaseOfferDto)`, `name`, `bannerTitle`, `bannerImageUrl`, `bannerImageUrlDark`, `storyImageUrl`.
- **`NextPurchaseOfferDto`:** `available(boolean)`, `campaignId(UUID)`, `discounts(List<PricingDiscountDto>)`.
- **Qeyd:** Yeni il kampaniyasında `usedByUser=false`, `nextPurchaseOffer.available=false`. `showCountdown` Yeni il üçün: last 7 days + eligible.

```json
{
  "id": "5e7c9d4a-0d65-4f6b-9e1a-2c0f4d8b1234",
  "code": "yeni_il_2027",
  "type": "BLACK_FRIDAY",
  "startsAt": "2027-01-01T00:00:00+04:00",
  "endsAt": "2027-01-31T23:59:59+04:00",
  "maxPercent": 40,
  "discounts": [
    { "months": 3, "percent": 20, "packageId": null },
    { "months": 6, "percent": 30, "packageId": null },
    { "months": 12, "percent": 40, "packageId": null }
  ],
  "eligible": true,
  "usedByUser": false,
  "showCountdown": false,
  "nextPurchaseOffer": {
    "available": true,
    "campaignId": "5e7c9d4a-0d65-4f6b-9e1a-2c0f4d8b1234",
    "discounts": [
      { "months": 3, "percent": 20, "packageId": null },
      { "months": 6, "percent": 30, "packageId": null },
      { "months": 12, "percent": 40, "packageId": null }
    ]
  },
  "name": "Yeni il – yeni sən",
  "bannerTitle": "Yeni il kampaniyası",
  "bannerImageUrl": "https://...",
  "bannerImageUrlDark": null,
  "storyImageUrl": "https://..."
}
```

### 3.2 Kampaniya landing
- **Method/Path:** `GET /api/v2/campaigns/active/landing`
- **Auth:** user context optional; response per-user flag-lar ehtiva edə bilər.
- **Headers/Cache:** `Cache-Control: no-store`.
- **Request:** body yoxdur. Locale `?lang` / `Accept-Language` (`az|en|ru`, fallback az).
- **Response 200:** `CampaignLandingDto` və ya `null`.

```json
{
  "campaignId": "5e7c9d4a-0d65-4f6b-9e1a-2c0f4d8b1234",
  "code": "yeni_il_2027",
  "locale": "az",
  "startsAt": "2027-01-01T00:00:00+04:00",
  "endsAt": "2027-01-31T23:59:59+04:00",
  "maxPercent": 40,
  "eligible": true,
  "usedByUser": false,
  "header": {
    "title": "...",
    "headline": "...",
    "subtitle": "..."
  },
  "options": [
    {
      "months": 3,
      "percent": 20,
      "label": "...",
      "packages": [
        {
          "packageId": 4,
          "optionId": 102,
          "name": "Platinum",
          "listPrice": 100.00,
          "finalPrice": 80.00,
          "savedAmount": 20.00,
          "currency": "AZN",
          "discountPercent": 20,
          "campaignApplied": true
        }
      ]
    }
  ],
  "terms": ["..."],
  "cta": { "title": "..." }
}
```

**Qeyd:** Landing text/labellər server tərəfində lokalizasiya olunur; frontend mətnləri sərt kodlamamalıdır.

### 3.3 Subscription home state
- **Method/Path:** `GET /api/v2/me/subscription-home-state`
- **Auth:** tələb olunur (`requireUser()`; yoxdursa `error.unauthorized`).
- **Response 200 (`SubscriptionHomeStateDto`):** `hasActiveSubscription(boolean)`, `showCountdown(boolean)`, `campaign(ActivePricingCampaignDto|null)`, `startingFrom(StartingFromDto|null)`, `nextPurchaseOffer(NextPurchaseOfferDto|null)`.
- **`StartingFromDto`:** `monthlyPrice`, `monthlyListPrice`, `months`, `currency`.

```json
{
  "hasActiveSubscription": false,
  "showCountdown": false,
  "campaign": { "...": "ActivePricingCampaignDto" },
  "startingFrom": {
    "monthlyPrice": 29.99,
    "monthlyListPrice": 39.99,
    "months": 12,
    "currency": "AZN"
  },
  "nextPurchaseOffer": null
}
```

### 3.4 Paket kataloqu (V4)
- **Method/Path:** `GET /api/v4/subscription-packages`
- **Auth:** UserContext istifadə olunur (user-specific pricing/campaign hesabı üçün).
- **Response 200:** `PackageV4Dto[]` (`id, name, currency, sortOrder, options[]`).
- **`PackageOptionV4Dto`:** `id`, `months`, `pricing(PricingDto)`.
- **`PricingDto`:** `listPrice`, `finalPrice`, `savedAmount`, `discountPercent`, `monthlyPrice`, `monthlyListPrice`, `campaignApplied`, `campaignId`.

### 3.5 Paket kataloqu (V5, campaign window/detail)
- **Method/Path:** `GET /api/v5/subscription-packages`
- **Auth:** UserContext istifadə olunur.
- **Response 200:** `PackageV5Dto[]`.
- **`PackageOptionV5Dto`:** `id`, `months`, `pricing(PlanPricingDto)`.
- **`PlanPricingDto`:** `basePrice`, `discountedPrice`, `discountPercent`, `monthlyBasePrice`, `monthlyDiscountedPrice`, `savedAmount`, `isDiscountApplied`, `discountEndsAt`, `campaignId`.

```json
[
  {
    "id": 4,
    "name": "Platinum",
    "currency": "AZN",
    "sortOrder": 1,
    "options": [
      {
        "id": 102,
        "months": 12,
        "pricing": {
          "basePrice": 120.00,
          "discountedPrice": 84.00,
          "discountPercent": 30,
          "monthlyBasePrice": 10.00,
          "monthlyDiscountedPrice": 7.00,
          "savedAmount": 36.00,
          "isDiscountApplied": true,
          "discountEndsAt": "2027-01-31T23:59:59+04:00",
          "campaignId": "5e7c9d4a-..."
        }
      }
    ]
  }
]
```

**Qeyd:** 1 aylıq planlar üçün kampaniya endirimi tətbiq olunmur (`durationMonths == 1` => discounted price yoxdur).

### 3.6 Checkout Preview (V2/V3/V4/V5)
- **Method/Path:** `POST /api/v2/checkout/preview`, `POST /api/v3/checkout/preview`, `POST /api/v4/checkout/preview`, `POST /api/v5/checkout/preview`
- **Auth:** UserContext tələb olunur (real tətbiqdə auth tələb edən endpoint; `getCurrentUserId()` istifadə olunur).
- **Request (`CheckoutPreviewRequestV2`):**

| Field | Type | Required | Qeyd |
|---|---|---:|---|
| `packageId` | Long | yes | `@NotNull`, `@JsonAlias("package_id")` |
| `optionId` | Long | yes | `@NotNull`, `@JsonAlias("option_id")` |
| `useFitCoin` | Boolean | no | `true` olduqda FitCoin tətbiq edilir; `false/null` olduqda tətbiq edilmir, amma balans göstərilə bilər |

```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": false
}
```

- **Response 200 (`CheckoutPreviewResponseV2`):** `packagePrice`, `campaign(PricingDto)`, `fitCoin`, `total`, `campaignApplied`, `currency`.
- **`fitCoin` (`FitCoinPart`):** `used`, `balanceCoins`, `balanceAmount`, `usedCoins`, `usedAmount`.

```json
{
  "packagePrice": 120.00,
  "campaign": {
    "listPrice": 120.00,
    "finalPrice": 84.00,
    "savedAmount": 36.00,
    "discountPercent": 30,
    "monthlyPrice": 7.00,
    "monthlyListPrice": 10.00,
    "campaignApplied": true,
    "campaignId": "5e7c9d4a-..."
  },
  "fitCoin": {
    "used": false,
    "balanceCoins": 10.00,
    "balanceAmount": 1.00,
    "usedCoins": 0.00,
    "usedAmount": 0.00
  },
  "total": 84.00,
  "campaignApplied": true,
  "currency": "AZN"
}
```

**Qeyd:** V2-V5 preview eyni service/DTO istifadə edir (`PricingCheckoutService.preview`), pricing eynidir. Checkout create üçün `expectedFinalAmount = total` göndərin.

### 3.7 Checkout Create V2 (Epoint only)
- **Method/Path:** `POST /api/v2/checkout`
- **Request (`CheckoutCreateRequestV2`):** `packageId`, `optionId`, `useFitCoin`, `is_installment` (Epoint widget flag), `expectedFinalAmount`.
- **Response 200 (`CheckoutCreateResponseV2`):** `orderId`, `status`, `amount`, `currency`, `payment`, `campaignApplied`, `campaignId`.

```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": false,
  "is_installment": 0,
  "expectedFinalAmount": 84.00
}
```

### 3.8 Checkout Create V3 (multi-rail)
- **Method/Path:** `POST /api/v3/checkout`
- **Request (`CheckoutCreateRequestV3`):** V2 sahələri + `paymentType`, `installmentProvider`, `installmentMonths`, `cardId`.
- **Allowed values (controller/DTO):** `paymentType`: `CARD|INSTALLMENT|APPLE_PAY|GOOGLE_PAY|SAVED_CARD`. `installmentProvider`: `TAMKART|BOLKART`.
- **Response:** `CheckoutCreateResponseV2`.

```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": false,
  "is_installment": 0,
  "expectedFinalAmount": 84.00,
  "paymentType": "INSTALLMENT",
  "installmentProvider": "TAMKART",
  "installmentMonths": 3,
  "cardId": null
}
```

### 3.9 Checkout Create V4 (Kapital əlavə)
- **Method/Path:** `POST /api/v4/checkout`
- **Request (`CheckoutCreateRequestV4`):** V3 kimi, amma `paymentType`-a `KAPITAL` əlavədir; `installmentProvider`-a `KAPITAL` əlavədir.
- **Allowed values:** `paymentType`: `CARD|KAPITAL|INSTALLMENT|APPLE_PAY|GOOGLE_PAY|SAVED_CARD`. `installmentProvider`: `TAMKART|BOLKART|KAPITAL`.
- **Response:** `CheckoutCreateResponseV2`.

```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": false,
  "expectedFinalAmount": 84.00,
  "paymentType": "KAPITAL"
}
```

### 3.10 Checkout Create V5 (campaign snapshot)
- **Method/Path:** `POST /api/v5/checkout`
- **Request:** `CheckoutCreateRequestV4` (V4 ilə eyni request contract).
- **Response 200 (`CheckoutCreateResponseV5`):** V2 response + `campaignCode`, `discountPercent`, `savedAmount`.

```json
{
  "orderId": "ord_1234abcd",
  "status": "pending_payment",
  "amount": 84.00,
  "currency": "AZN",
  "payment": {
    "provider": "epoint",
    "paymentUrl": "https://...",
    "status": "success",
    "paymentIntentClientSecret": null
  },
  "campaignApplied": true,
  "campaignId": "5e7c9d4a-...",
  "campaignCode": "yeni_il_2027",
  "discountPercent": 30,
  "savedAmount": 36.00
}
```

**Qeyd:** `payment` obyekti `CheckoutPaymentInfoDto`-dur (order DTO). Real sahələr payment implementasiyasından asılıdır; controller/service kodunda istifadə olunan sahələr: `provider`, `paymentUrl`, `status`, `paymentIntentClientSecret`.

## 4. Mobile App Integration (addım-addım)

1. **Kampaniya state-i al:** `GET /api/v2/campaigns/active` və/və ya `GET /api/v2/me/subscription-home-state`.
2. **Paketləri al:** mümkün olduqda V5 `GET /api/v5/subscription-packages` (campaign window/detail üçün). V4 də mövcuddur (`PricingDto` formatı).
3. **UI qiyməti:** `isDiscountApplied/campaignApplied` true olduqda `discounted/final` qiyməti əsas qiymət kimi göstər, `base/list` qiyməti üstündən xətt çəkilmiş köhnə qiymət kimi göstər. Endirim faizi və `savedAmount` yalnız backenddən gələn dəyərlərdir.
4. **Countdown/badge:** `campaign.showCountdown`, `campaign.endsAt`, `discountEndsAt` backend dəyərlərinə əsasən göstər. Özünüz eligibility qaydasını təxmin etməyin.
5. **Preview:** istifadəçi paket/option seçəndə `POST /api/v5/checkout/preview` (və ya istifadə olunan versiya) çağır. `useFitCoin` seçimini göndər.
6. **Create:** preview cavabındakı `total`-ı `expectedFinalAmount` kimi göndər. Ödəniş metoduna uyğun endpoint versiyasını seç (V2 yalnız Epoint/card flow; V3/V4/V5 multi-rail).
7. **Ödəniş redirect/3DS:** `payment.paymentUrl` varsa aç (webview/redirect). `SAVED_CARD` üçün `paymentUrl` null ola bilər (server-side immediate charge) — bu halda order status-u poll et.
8. **Polling:** checkout controller-ləri `GET /api/v2/me/payments/order/{orderId}` poll etməyi göstərir. Bu endpoint payment-backend `UserPaymentHistoryControllerV2` üzrə tanımlanıb; response `PaymentOrderStatusV2Response`: `{ status, transactionId }` (status enum: `SUCCESS | FAILED | CANCELLED | PENDING`; `transactionId` nullable — qəbz endpointi `GET /api/v1/me/payments/history/{transactionId}` ilə).
9. **Xəta handling:** 409 `error.price_changed` gəlsə qiymət dəyişib — yeni preview al və UI-ni yenilə. 409 `error.active_subscription_exists` gəlsə aktiv subscription konflikti var.

**Frontend hesablamamalıdır:** final payable, discount percent, saved amount, FitCoin applied amount, campaign eligibility. Bütün bunlar backend-dən alınmalıdır.

## 5. Web Frontend Integration

- Kataloq üçün V5 endpoint-i üstün tutun: `PlanPricingDto` discount window (`discountEndsAt`) və `isDiscountApplied` verir.
- Kampaniya banner/landing üçün `/api/v2/campaigns/active` və `/api/v2/campaigns/active/landing` istifadə edin; `null` body “kampaniya yoxdur” deməkdir.
- `PRICE_DERIVED` və `yeni_il_2027` uyğunluğu: backend type-aware helper-lərlə price-derived-i tanıyır; UI-da kampaniya kodunu sərt şəkildə tək şərt kimi saxlamaq əvəzinə backend-dən gələn `campaignApplied/isDiscountApplied/campaign` obyektinə əsaslanın.
- Checkout: preview → create ardıcıllığı saxlayın; `expectedFinalAmount` göndərin.
- `Cache-Control: no-store` olan landing endpoint-i cache-ləməyin.
- i18n: landing və active campaign name/banner sahələri server-side lokalizasiya olunmuş gəlir; dashboard/admin lokal mətnləri frontend i18n-də olmalıdır.

## 6. Checkout Flow

1. İstifadəçi paket/option seçir.
2. Frontend `POST /api/v{2..5}/checkout/preview` çağırır (`packageId`, `optionId`, `useFitCoin`).
3. Backend package/option-u tapır, aktiv/kampaniya eligibility-ni yoxlayır, pricing + FitCoin hesablayır, `total` qaytarır.
4. İstifadəçi ödəniş metodunu seçir.
5. Frontend create endpoint-inə (`v2/v3/v4/v5`) request göndərir; `expectedFinalAmount=preview.total`.
6. Backend server-side yenidən quote hesablayır (`createInternal`): aktiv subscription guard, price match, payable > 0, route resolve, payment initiation.
7. Backend order snapshot yaradır (kampaniya tətbiq olunubsa campaign fields ilə), payment info qaytarır.
8. Frontend `payment.paymentUrl` varsa açır; SAVED_CARD/3DS hallarında status-u poll edir.
9. Uğur/başarısızlıq yekun statusu payment/order status endpoint-i ilə təsdiqlənir (poll).

**Versiya fərqləri:**
- V2 create: Epoint-only (`is_installment` Epoint widget flag).
- V3 create: multi-rail (`CARD/INSTALLMENT/APPLE_PAY/GOOGLE_PAY/SAVED_CARD`, provider `TAMKART/BOLKART`).
- V4 create: V3 + `KAPITAL` card HPP və `INSTALLMENT+KAPITAL` Taksit (3/6/12).
- V5 create: V4 ilə eyni request/rails, amma response-da `campaignCode/discountPercent/savedAmount` əlavədir.

## 7. Payment Methods

| paymentType | Versiya | Tələb olunan sahələr | Provider | FitCoin | Kampaniya |
|---|---|---|---|---|---|
| `CARD` (default) | v2/v3/v4/v5 | `packageId, optionId, expectedFinalAmount` | Epoint | preview/create quote üzrə mümkündür (server qaydası ilə) | kampaniya varsa qiymətə tətbiq olunur |
| `INSTALLMENT` + `TAMKART` | v3/v4/v5 | `installmentProvider=TAMKART`, `installmentMonths>0` | ABB | **Xeyr** (BNPL/partial rail) | kampaniya qiyməti payable-a təsir edir; FitCoin yoxdur |
| `INSTALLMENT` + `BOLKART` | v3/v4/v5 | `installmentProvider=BOLKART`, `installmentMonths>0` | BOB | **Xeyr** | kampaniya qiyməti payable-a təsir edir; FitCoin yoxdur |
| `KAPITAL` | v4/v5 | `paymentType=KAPITAL` | Kapital HPP (card, no taksit) | normal checkout qaydası; Kapital initiator coin tətbiq etmir | kampaniya qiyməti payable-a təsir edir |
| `INSTALLMENT` + `KAPITAL` | v4/v5 | `installmentProvider=KAPITAL`, `installmentMonths` 3/6/12 | Kapital Taksit | **Xeyr** | kampaniya qiyməti payable-a təsir edir; FitCoin yoxdur |
| `APPLE_PAY` | v3/v4/v5 | `paymentType=APPLE_PAY` | Epoint wallet widget | quote qaydası | kampaniya qiyməti ilə pre-priced widget |
| `GOOGLE_PAY` | v3/v4/v5 | `paymentType=GOOGLE_PAY` | Epoint wallet widget | quote qaydası | kampaniya qiyməti ilə pre-priced widget |
| `SAVED_CARD` | v3/v4/v5 | `paymentType=SAVED_CARD`, `cardId` | Epoint saved card | quote qaydası | kampaniya qiyməti ilə server-side charge |

**Qeydlər:**
- `is_installment` yalnız Epoint CARD widget flag üçündür; ABB/BOB/Kapital route-larına provider installment flag kimi ötürülmür.
- `installmentMonths` tələb olunur (`error.installment_months_required`).
- Dəstəklənməyən provider/type => `error.installment_provider_invalid` / `error.payment_type_invalid`.
- SAVED_CARD üçün `cardId` boşdursa => `error.card_id_required`.
- `INVALID_ARGUMENT` (gRPC/payment-backend) => `error.installment_not_supported`.

## 8. Error Handling

### Error response formatı (GlobalExceptionHandler)
`BaseException` üçün:

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "error.price_changed",
    "message": "...localized...",
    "status": 409,
    "path": "/api/v5/checkout",
    "timestamp": "2026-12-25T12:00:00Z",
    "details": null
  }
}
```

Validation (`MethodArgumentNotValidException`) üçün `code="VALIDATION_ERROR"`, `status=400`, `details.fieldIssues` map-i olur.
JSON parse xətası: `HTTP_MESSAGE_NOT_READABLE`, 400.
Unhandled runtime: `RUNTIME_EXCEPTION`, 500.

### Checkout/campaign ilə bağlı real error code-lar
- `error.unauthorized` (401) — `/me/subscription-home-state` user yoxdursa.
- `error.plan_not_found` — package tapılmadı/aktiv deyil.
- `error.duration_config_not_found` — option yoxdur və ya option qiymət/duration etibarsızdır.
- `error.price_changed` (409/400) — `expectedFinalAmount` preview total ilə uyğun gəlmir; və ya payable <= 0.
- `error.active_subscription_exists` (409) — aktiv/frozen subscription var və kampaniya növbəti alış istisnası tətbiq olunmur.
- `error.payment_type_invalid` (400).
- `error.installment_provider_invalid` (400).
- `error.installment_months_required` (400).
- `error.card_id_required` (400).
- `error.installment_not_supported` (400) — payment provider installment qaydasını rədd edir.

### Frontend davranışı
- `error.price_changed`: preview-u yenilə, istifadəçiyə qiymətin yeniləndiyini göstər, yeni total ilə davam et.
- `error.active_subscription_exists`: checkout-u blokla, aktiv abunəlik mesajı göstər.
- Validation/xətalı field: `details.fieldIssues` göstər.
- 5xx/payment initiation failure: ümumi “ödəniş başladıla bilmədi” mesajı + retry.

## 9. Integration Examples

### Preview request
```http
POST /api/v5/checkout/preview
Content-Type: application/json
Accept-Language: az
X-User-Id: 123
```
```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": true
}
```

### V5 create (Kapital card)
```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": false,
  "expectedFinalAmount": 84.00,
  "paymentType": "KAPITAL"
}
```

### V5 create (Tamkart installment)
```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": false,
  "expectedFinalAmount": 84.00,
  "paymentType": "INSTALLMENT",
  "installmentProvider": "TAMKART",
  "installmentMonths": 6
}
```

### V5 create (saved card)
```json
{
  "packageId": 4,
  "optionId": 102,
  "useFitCoin": false,
  "expectedFinalAmount": 84.00,
  "paymentType": "SAVED_CARD",
  "cardId": "card_abc123"
}
```

## 10. Developer Checklist

- [ ] `/api/v2/campaigns/active` `null` body halını işləyirəm.
- [ ] Qiymətləri backend-dən göstərirəm (`list/final/discounted/base`), özüm faiz/total hesablamıram.
- [ ] 1 aylıq planın kampaniyasız qala biləcəyini nəzərə alıram.
- [ ] Preview-dan gələn `total`-ı `expectedFinalAmount` kimi göndərirəm.
- [ ] `error.price_changed` zamanı preview-u yeniləyirəm.
- [ ] `useFitCoin` preview və create-də eyni niyyətlə göndərilir.
- [ ] BNPL/installment seçildikdə FitCoin-in tətbiq olunmadığını UI-da da düzgün mesajlandırıram.
- [ ] SAVED_CARD üçün `paymentUrl` null ola biləcəyini nəzərə alıram.
- [ ] `payment.paymentUrl` varsa redirect/webview açır, sonra order status poll edirəm.
- [ ] Kampaniya `eligible=false` və ya `campaignApplied=false` olduqda adi qiyməti göstərirəm.
- [ ] V5 create cavabındakı `campaignCode/discountPercent/savedAmount` yalnız tətbiq olunubsa gözlənilir.

## 11. Vacib qeydlər

- Qiymət hesablaması backend mənbəlidir: `priceStandard` + campaign rules + FitCoin qaydası serverdə tətbiq olunur.
- Frontend endirim faizini ayrıca hesablamamalıdır; `discountPercent`/`savedAmount` backend-dən gəlir.
- Kampaniya endirimi kampaniya cədvəlində sabit faiz kimi saxlanılmır; option üzrə `campaignPriceDiscounted` və `priceStandard`-dan derive olunur.
- BNPL/installment (ABB Tamkart, BOB Bolkart, Kapital Taksit/Böl ödə axınları daxil) üçün FitCoin tətbiq edilmir.
- Yeni il 2027 eligibility subscription bitmə qaydasına əsaslanır (cutoff: `31.01.2027 23:59:59 +04:00`, Baku). FROZEN üçün freeze uzadılması nəzərə alınır.
- `usedByUser` Yeni il 2027 kampaniyasında `false` saxlanılır; redemption/used-by-user məhdudiyyəti non-Yeni-il kampaniyalar üçün nəzərdə tutulub.
- Mövcud endpoint contract-ları saxlanılıb; V5 additive olaraq V4 request-i ilə işləyir və əlavə response sahələri verir.

## Aydınlaşdırılmalı / bu sənəddə tam təsdiqlənməyən məqamlar

- `GET /api/v2/me/payments/order/{orderId}` endpoint'i payment-backend `UserPaymentHistoryControllerV2` (`/api/v2/me/payments` mapping, `@GetMapping("/order/{orderId}")`) kimi tanımlanıb; response `PaymentOrderStatusV2Response`: `status` (`SUCCESS | FAILED | CANCELLED | PENDING`) və `transactionId` (nullable). HTTP status: 200 (status tapıldı), 401 (user yoxdursa).
- `CheckoutPaymentInfoDto` (checkout create/create-v5 response-də `payment` obyekti) tam sahələri: `provider` (`epoint | abb | bob | kapital | apple_pay | google_pay | saved_card`), `paymentIntentClientSecret` (APPLE_PAY/GOOGLE_PAY üçün Epoint transaction id; çox hissə də null), `paymentUrl` (WebView/redirect; SAVED_CARD null ola bilər), `status` (PAYMENT başlangıcı statusu).
- `PricingDiscountDto` daxili strukturu akt campaign/landing/HomeState cavablarında mövcud: `months`, `percent`, `packageId` (`null` = bütün paketlər).
- Security konfiqurasiyası (endpoint-lərin public/private olması) controller kodundan deyil, security layer-dən asılı ola bilər; `UserContext` və `requireUser()` faktları qeyd edilib.
