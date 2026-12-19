package az.fitnest.order.landing;

import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LandingPackageLoaderTest {

    @Test
    void showsTheDiscountedPriceAndFallsBackToThePlansVisits() {
        SubscriptionPackage plan = new SubscriptionPackage();
        plan.setCurrency("AZN");
        plan.setEntryLimit(12);
        PackageOption option = new PackageOption();
        option.setDurationMonths(1);
        option.setPriceStandard(new BigDecimal("45.00"));
        assertEquals(new LandingPackages.Option(null, 1, 12, new BigDecimal("45.00"), new BigDecimal("45.00"), "AZN"),
                LandingPackageLoader.option(plan, option));

        option.setPriceDiscounted(new BigDecimal("30.00"));
        option.setEntryLimit(10);
        assertEquals(new LandingPackages.Option(null, 1, 10, new BigDecimal("45.00"), new BigDecimal("30.00"), "AZN"),
                LandingPackageLoader.option(plan, option));
    }
}
