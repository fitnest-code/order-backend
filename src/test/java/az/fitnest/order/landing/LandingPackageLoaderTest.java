package az.fitnest.order.landing;

import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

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

    @Test
    void thePopularPlanIsTheShownOneWithMostSubscriptionsAndTiesGoToTheHigherPlan() {
        List<SubscriptionPackage> shown = List.of(plan(1L), plan(2L), plan(3L));

        assertEquals(2L, LandingPackageLoader.mostPopular(shown,
                List.<Object[]>of(new Object[]{1L, 5L}, new Object[]{2L, 9L}, new Object[]{3L, 4L})));
        // A hidden plan (id 7) never wins, however many it has; a null plan id is skipped.
        assertEquals(1L, LandingPackageLoader.mostPopular(shown,
                List.<Object[]>of(new Object[]{1L, 5L}, new Object[]{7L, 99L}, new Object[]{null, 50L})));
        assertEquals(3L, LandingPackageLoader.mostPopular(shown,
                List.<Object[]>of(new Object[]{1L, 5L}, new Object[]{3L, 5L})));
        assertNull(LandingPackageLoader.mostPopular(shown, List.of()));
    }

    private static SubscriptionPackage plan(Long id) {
        SubscriptionPackage plan = new SubscriptionPackage();
        plan.setId(id);
        return plan;
    }
}
