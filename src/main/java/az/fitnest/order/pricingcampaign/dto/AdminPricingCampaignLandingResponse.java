package az.fitnest.order.pricingcampaign.dto;

import java.util.List;
import java.util.UUID;

public record AdminPricingCampaignLandingResponse(
        UUID campaignId,
        List<AdminPricingCampaignLandingLocaleDto> locales) {}
