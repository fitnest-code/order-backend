package az.fitnest.order.pricingcampaign.controller;

import az.fitnest.order.pricingcampaign.dto.ActivePricingCampaignDto;
import az.fitnest.order.pricingcampaign.dto.CampaignLandingDto;
import az.fitnest.order.pricingcampaign.dto.NextPurchaseOfferDto;
import az.fitnest.order.pricingcampaign.dto.PricingDiscountDto;
import az.fitnest.order.pricingcampaign.dto.SubscriptionHomeStateDto;
import az.fitnest.order.pricingcampaign.service.PricingCampaignLandingService;
import az.fitnest.order.pricingcampaign.service.PricingCampaignService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class PricingCampaignControllerContractTest {

    private static final OffsetDateTime START = OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneOffset.ofHours(4));
    private static final OffsetDateTime END = OffsetDateTime.of(2027, 1, 31, 23, 59, 59, 0, ZoneOffset.ofHours(4));

    @Mock PricingCampaignService campaignService;
    @Mock PricingCampaignLandingService landingService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private ActivePricingCampaignDto activeDto(UUID id) {
        List<PricingDiscountDto> discounts = List.of(
                new PricingDiscountDto(3, new BigDecimal("20")),
                new PricingDiscountDto(6, new BigDecimal("35")),
                new PricingDiscountDto(12, new BigDecimal("40")));
        return new ActivePricingCampaignDto(id, "yeni_il_2027", "BLACK_FRIDAY", START, END,
                40, discounts, true, false, false,
                new NextPurchaseOfferDto(true, id, discounts),
                "Yeni il – yeni sən", "title", null, null, null);
    }

    @Test
    void active_returnsBlackFridayAndDiscounts() throws Exception {
        UUID id = UUID.randomUUID();
        when(campaignService.findActiveForUser(null, "AZ")).thenReturn(Optional.of(activeDto(id)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PricingCampaignController(campaignService, landingService)).build();

        mvc.perform(get("/api/v2/campaigns/active").header("Accept-Language", "az"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("yeni_il_2027"))
                .andExpect(jsonPath("$.type").value("BLACK_FRIDAY"))
                .andExpect(jsonPath("$.maxPercent").value(40))
                .andExpect(jsonPath("$.discounts[0].months").value(3))
                .andExpect(jsonPath("$.discounts[0].percent").value(20))
                .andExpect(jsonPath("$.discounts[2].months").value(12))
                .andExpect(jsonPath("$.discounts[2].percent").value(40));
    }

    @Test
    void landing_returnsPayload() throws Exception {
        UUID id = UUID.randomUUID();
        CampaignLandingDto landing = new CampaignLandingDto(id, "yeni_il_2027", "az", START, END, 40, true, false,
                new CampaignLandingDto.Header("t", "h", "s"), List.of(), List.of("term"), new CampaignLandingDto.Cta("cta"));
        when(landingService.findActiveLanding(null, "AZ")).thenReturn(Optional.of(landing));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PricingCampaignController(campaignService, landingService)).build();

        mvc.perform(get("/api/v2/campaigns/active/landing").header("Accept-Language", "az"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("yeni_il_2027"))
                .andExpect(jsonPath("$.maxPercent").value(40));
    }

    @Test
    void homeState_returnsSameCampaignShape() throws Exception {
        UUID id = UUID.randomUUID();
        ActivePricingCampaignDto active = activeDto(id);
        SubscriptionHomeStateDto home = new SubscriptionHomeStateDto(false, false, active, null, active.nextPurchaseOffer());
        when(campaignService.homeState(55L, "AZ")).thenReturn(home);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(55L, "n/a", List.of()));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SubscriptionHomeStateController(campaignService)).build();

        mvc.perform(get("/api/v2/me/subscription-home-state").header("Accept-Language", "az"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campaign.code").value("yeni_il_2027"))
                .andExpect(jsonPath("$.campaign.type").value("BLACK_FRIDAY"))
                .andExpect(jsonPath("$.campaign.maxPercent").value(40))
                .andExpect(jsonPath("$.campaign.discounts[1].months").value(6))
                .andExpect(jsonPath("$.campaign.discounts[1].percent").value(35));
    }
}
