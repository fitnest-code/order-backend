package az.fitnest.order.pricingcampaign.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;
import java.util.List;

public record AdminPricingCampaignRequest(
        @NotBlank String code,
        String type,
        @NotNull OffsetDateTime startsAt,
        @NotNull OffsetDateTime endsAt,
        Integer maxPercent,
        @Valid List<PricingDiscountDto> discounts,
        Localized name,
        Localized bannerTitle,
        String bannerImageUrl,
        String bannerImageUrlDark,
        String storyImageUrl,
        Localized bannerImageUrls,
        Localized storyImageUrls,
        Localized pushTitle,
        Localized pushBody,
        Localized pushLast12hTitle,
        Localized pushLast12hBody) {

    public record Localized(String az, String ru, String en) {}
}
