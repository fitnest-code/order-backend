package az.fitnest.order.service.impl;

import az.fitnest.order.model.entity.PlanBenefit;
import az.fitnest.order.model.entity.SubscriptionPackage;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class ReplaceBenefitsTest {

    @Test
    void keepsValidIconsAndDropsRepeatsAndBadKeys() {
        SubscriptionPackage pkg = new SubscriptionPackage();
        SubscriptionPackageAdminService.replaceBenefits(pkg, Arrays.asList(
                new PlanBenefit(" Fitness zal ", "dumbbell"),
                new PlanBenefit("fitness ZAL", "snow"),
                new PlanBenefit("Proteyn", "<script>"),
                new PlanBenefit("Hovuz", "/api/v1/media/stream/42"),
                new PlanBenefit("Spa", "https://evil.example/x.png"),
                new PlanBenefit("  ", "snow"),
                null));

        assertThat(pkg.getBenefits()).containsExactly(
                new PlanBenefit("Fitness zal", "dumbbell"),
                new PlanBenefit("Proteyn", null),
                new PlanBenefit("Hovuz", "/api/v1/media/stream/42"),
                new PlanBenefit("Spa", null));
    }
}
