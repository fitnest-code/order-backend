package az.fitnest.order.pricingcampaign.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "Active seasonal pricing campaign (Black Friday, Həmrəylik, …). "
        + "Banner/story fields are admin-editable CMS; null image URLs mean the app should keep its bundled fallback art.")
public record ActivePricingCampaignDto(
        UUID id,
        String code,
        String type,
        OffsetDateTime startsAt,
        OffsetDateTime endsAt,
        Integer maxPercent,
        List<PricingDiscountDto> discounts,
        boolean eligible,
        boolean usedByUser,
        boolean showCountdown,
        NextPurchaseOfferDto nextPurchaseOffer,
        @Schema(description = "Localized campaign display name") String name,
        @Schema(description = "Localized homepage banner title") String bannerTitle,
        @Schema(description = "Homepage banner image URL (light)") String bannerImageUrl,
        @Schema(description = "Homepage banner image URL (dark); optional") String bannerImageUrlDark,
        @Schema(description = "Story intro / page-1 image URL; optional") String storyImageUrl) {}
