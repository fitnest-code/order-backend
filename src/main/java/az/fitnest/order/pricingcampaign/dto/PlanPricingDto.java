package az.fitnest.order.pricingcampaign.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Mobile plan pricing for Yeni il campaign (price-derived discount). */
public record PlanPricingDto(
        BigDecimal basePrice,
        BigDecimal discountedPrice,
        BigDecimal discountPercent,
        BigDecimal monthlyBasePrice,
        BigDecimal monthlyDiscountedPrice,
        BigDecimal savedAmount,
        @JsonProperty("isDiscountApplied") boolean isDiscountApplied,
        OffsetDateTime discountEndsAt,
        UUID campaignId) {}