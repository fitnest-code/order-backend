package az.fitnest.order.pricingcampaign.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** One locale row of pricing_campaign_landing_i18n for admin edit. */
public record AdminPricingCampaignLandingLocaleDto(
        @NotBlank String locale,
        @NotBlank String title,
        @NotBlank String headline,
        @NotBlank String subtitle,
        @NotBlank String optionLabelTemplate,
        @NotBlank String ctaTitle,
        @NotNull List<String> terms) {}
