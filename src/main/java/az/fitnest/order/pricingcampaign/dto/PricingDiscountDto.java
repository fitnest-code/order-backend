package az.fitnest.order.pricingcampaign.dto;

import java.math.BigDecimal;

/**
 * One discount tier: {@code months} -> {@code percent} off the list price.
 * {@code packageId == null} means the tier applies to all packages.
 */
public record PricingDiscountDto(Integer months, BigDecimal percent, Long packageId) {
    public PricingDiscountDto(Integer months, BigDecimal percent) {
        this(months, percent, null);
    }
}
