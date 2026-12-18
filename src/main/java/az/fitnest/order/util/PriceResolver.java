package az.fitnest.order.util;

import az.fitnest.order.model.entity.PackageOption;

import java.math.BigDecimal;

/**
 * The one place that decides which plan-option price is used where.
 *
 * <p>Two rules exist today and they differ when {@code priceDiscounted} is set (see the
 * consumer notes below). Both are kept as-is; call sites must pick one by name.
 */
public final class PriceResolver {

    private PriceResolver() {
    }

    /**
     * List price for campaign pricing (v2-v4 checkout, pricing-campaign catalogs): {@code priceStandard}
     * only. {@code priceDiscounted} must never leak into campaign pricing.
     */
    public static BigDecimal listPrice(PackageOption option) {
        return option.getPriceStandard();
    }

    /**
     * Price a customer pays without a pricing campaign (v1 catalog, landing, promo quote, v1 checkout,
     * gRPC setCharge fallback, subscription display): {@code priceDiscounted} when set, else {@code priceStandard}.
     */
    public static BigDecimal payablePrice(PackageOption option) {
        return option.getPriceDiscounted() != null ? option.getPriceDiscounted() : option.getPriceStandard();
    }
}
