package az.fitnest.order.util;

import az.fitnest.order.model.entity.PackageOption;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PriceResolverTest {

    private static PackageOption option(String standard, String discounted) {
        PackageOption o = new PackageOption();
        o.setPriceStandard(new BigDecimal(standard));
        o.setPriceDiscounted(discounted == null ? null : new BigDecimal(discounted));
        return o;
    }

    @Test
    void listPrice_isAlwaysStandard() {
        assertEquals(new BigDecimal("100"), PriceResolver.listPrice(option("100", "80")));
        assertEquals(new BigDecimal("100"), PriceResolver.listPrice(option("100", null)));
    }

    @Test
    void payablePrice_prefersDiscountedElseStandard() {
        assertEquals(new BigDecimal("80"), PriceResolver.payablePrice(option("100", "80")));
        assertEquals(new BigDecimal("100"), PriceResolver.payablePrice(option("100", null)));
    }
}
