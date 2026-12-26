package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.pricingcampaign.dto.PackageV4Dto;
import az.fitnest.order.pricingcampaign.dto.PricingDto;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignStatus;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * SCRUM-324 (Req 7): for an eligible user within the Yeni il 2027 window, the v4 catalog's
 * option pricing block carries {@code finalPrice = campaignPriceDiscounted}
 * (here: the campaign-derived final price), with campaignApplied=true.
 */
@ExtendWith(MockitoExtension.class)
class PricingPackageCatalogV4ServiceTest {

    private static final Long USER_ID = 42L;

    @Mock SubscriptionPackageRepository packageRepository;
    @Mock PricingCampaignService campaignService;

    @Test
    void v4CatalogOptionPricingUsesCampaignDiscountedFinalPrice() {
        SubscriptionPackage pkg = new SubscriptionPackage();
        pkg.setId(1L);
        pkg.setName("3 ay");
        pkg.setCurrency("AZN");
        pkg.setSortOrder(0);
        pkg.setIsActive(true);

        PackageOption opt = new PackageOption();
        opt.setId(10L);
        opt.setDurationMonths(3);
        opt.setPriceStandard(new BigDecimal("1000.00"));
        opt.setIsActive(true);
        pkg.setOptions(Set.of(opt));

        PricingCampaign campaign = new PricingCampaign();
        campaign.setId(UUID.randomUUID());
        campaign.setCode(PricingCampaignService.YENI_IL_2027_CODE);
        campaign.setType("BLACK_FRIDAY");
        campaign.setStatus(PricingCampaignStatus.ACTIVE);
        campaign.setStartsAt(PricingCampaignService.YENI_IL_2027_START);
        campaign.setEndsAt(PricingCampaignService.YENI_IL_2027_END);

        // Eligible user: the campaign applies and the option's campaign price is 800.
        when(packageRepository.findByIsActiveTrueOrdered()).thenReturn(List.of(pkg));
        when(campaignService.applicableCampaign(USER_ID)).thenReturn(Optional.of(campaign));
        when(campaignService.computePricing(opt, campaign, USER_ID))
                .thenReturn(new PricingDto(new BigDecimal("1000.00"), new BigDecimal("800.00"),
                        new BigDecimal("200.00"), new BigDecimal("20"), new BigDecimal("266.67"),
                        new BigDecimal("333.33"), true, campaign.getId()));

        List<PackageV4Dto> result = new PricingPackageCatalogV4Service(packageRepository, campaignService)
                .getPackages(USER_ID);

        assertEquals(1, result.size());
        assertEquals(1, result.get(0).options().size());
        PricingDto pricing = result.get(0).options().get(0).pricing();
        assertEquals(0, new BigDecimal("800.00").compareTo(pricing.finalPrice()));
        assertTrue(pricing.campaignApplied());
        assertEquals(campaign.getId(), pricing.campaignId());
    }

    @Test
    void v4CatalogIneligibleUserGetsListPrice() {
        SubscriptionPackage pkg = new SubscriptionPackage();
        pkg.setId(1L);
        pkg.setName("3 ay");
        pkg.setCurrency("AZN");
        pkg.setSortOrder(0);
        pkg.setIsActive(true);

        PackageOption opt = new PackageOption();
        opt.setId(10L);
        opt.setDurationMonths(3);
        opt.setPriceStandard(new BigDecimal("1000.00"));
        opt.setIsActive(true);
        pkg.setOptions(Set.of(opt));

        when(packageRepository.findByIsActiveTrueOrdered()).thenReturn(List.of(pkg));
        when(campaignService.applicableCampaign(USER_ID)).thenReturn(Optional.empty());
        when(campaignService.computePricing(opt, null, USER_ID))
                .thenReturn(new PricingDto(new BigDecimal("1000.00"), new BigDecimal("1000.00"),
                        BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("333.33"),
                        new BigDecimal("333.33"), false, null));

        List<PackageV4Dto> result = new PricingPackageCatalogV4Service(packageRepository, campaignService)
                .getPackages(USER_ID);

        PricingDto pricing = result.get(0).options().get(0).pricing();
        assertEquals(0, new BigDecimal("1000.00").compareTo(pricing.finalPrice()));
        org.junit.jupiter.api.Assertions.assertFalse(pricing.campaignApplied());
        org.junit.jupiter.api.Assertions.assertNull(pricing.campaignId());
    }
}
