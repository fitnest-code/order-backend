package az.fitnest.order.landing;

import java.math.BigDecimal;
import java.util.List;

/** The plans a visitor can buy. */
public record LandingPackages(List<Plan> items) {

    public record Plan(Long packageId, String name, List<String> benefits, List<Option> options) {
    }

    /** {@code price} is what the visitor pays; {@code basePrice} is the price before a discount. */
    public record Option(Long optionId, int durationMonths, int visitLimit, BigDecimal basePrice, BigDecimal price,
                         String currency) {
    }
}
