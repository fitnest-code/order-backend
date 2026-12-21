package az.fitnest.order.service.dashboard;

import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DashboardCampaignNameTest {

    private static PricingCampaign campaign(String code, String type, String nameAz, String nameEn) {
        PricingCampaign campaign = new PricingCampaign();
        campaign.setCode(code);
        campaign.setType(type);
        campaign.setNameAz(nameAz);
        campaign.setNameEn(nameEn);
        return campaign;
    }

    @Test
    void prefersTheAzerbaijaniName() {
        assertEquals("Həmrəylik kampaniyası",
                DashboardSubscriptionService.campaignName(campaign("hemreyilik_2026", "SEASONAL_SALE", " Həmrəylik kampaniyası ", "Solidarity")));
    }

    @Test
    void fallsBackToTheEnglishName() {
        assertEquals("Solidarity", DashboardSubscriptionService.campaignName(campaign("x", "SEASONAL_SALE", " ", "Solidarity")));
    }

    @Test
    void namesAnUnnamedCampaignByItsType() {
        // Prod's bf_2026 has no names at all.
        assertEquals("Black Friday", DashboardSubscriptionService.campaignName(campaign("bf_2026", "BLACK_FRIDAY", null, "")));
    }

    @Test
    void anUnnamedSeasonalSaleKeepsItsCode() {
        assertEquals("spring_2027", DashboardSubscriptionService.campaignName(campaign("spring_2027", "SEASONAL_SALE", null, null)));
    }
}
