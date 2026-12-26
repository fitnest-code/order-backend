package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.exception.ConflictException;
import az.fitnest.order.pricingcampaign.dto.AdminPricingCampaignRequest;
import az.fitnest.order.pricingcampaign.dto.AdminPricingCampaignResponse;
import az.fitnest.order.pricingcampaign.dto.PricingDiscountDto;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignStatus;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignLandingI18nRepository;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * SCRUM-324: admin rules for the Yeni il 2027 campaign:
 * canonical window, forced BLACK_FRIDAY type, and no overlapping ACTIVE campaigns.
 */
@ExtendWith(MockitoExtension.class)
class PricingCampaignAdminServiceTest {

    private static final ZoneOffset BAKU = ZoneOffset.ofHours(4);

    @Mock PricingCampaignRepository repository;
    @Mock PricingCampaignLandingI18nRepository landingRepository;
    @Mock PricingCampaignService campaignService;

    private PricingCampaignAdminService service;

    @BeforeEach
    void setUp() {
        service = new PricingCampaignAdminService(repository, landingRepository, new ObjectMapper(), campaignService);
    }

    private AdminPricingCampaignRequest req(String code, String type,
                                             OffsetDateTime startsAt, OffsetDateTime endsAt,
                                             Integer maxPercent, List<PricingDiscountDto> discounts) {
        return new AdminPricingCampaignRequest(code, type, startsAt, endsAt, maxPercent, discounts,
                null, null, null, null, null, null, null, null, null, null, null);
    }

    private static PricingCampaign campaign(UUID id, String code, String type,
                                            OffsetDateTime startsAt, OffsetDateTime endsAt) {
        PricingCampaign c = new PricingCampaign();
        c.setId(id);
        c.setCode(code);
        c.setType(type);
        c.setStatus(PricingCampaignStatus.DRAFT);
        c.setStartsAt(startsAt);
        c.setEndsAt(endsAt);
        c.setMaxPercent(30);
        return c;
    }

    // yeni_il_2027: canonical window + BLACK_FRIDAY type regardless of bogus dates
    @Test
    void createYeniIl2027_ForcesCanonicalWindowAndBlackFridayType() {
        when(repository.findByCode("yeni_il_2027")).thenReturn(Optional.empty());
        when(repository.findByStatus(PricingCampaignStatus.ACTIVE)).thenReturn(List.of());
        when(repository.save(any(PricingCampaign.class))).thenAnswer(inv -> inv.getArgument(0));
        when(campaignService.resolveDiscounts(any())).thenReturn(List.of());
        when(campaignService.resolveMaxPercent(any(), any())).thenReturn(40);

        // Bogus window in the request must be overridden by the canonical one.
        AdminPricingCampaignResponse res = service.create(req(
                "yeni_il_2027", null,
                OffsetDateTime.of(2026, 12, 1, 0, 0, 0, 0, BAKU),
                OffsetDateTime.of(2027, 1, 15, 0, 0, 0, 0, BAKU),
                null, null));

        assertEquals("yeni_il_2027", res.code());
        assertEquals("BLACK_FRIDAY", res.type());
        assertEquals(PricingCampaignService.YENI_IL_2027_START, res.startsAt());
        assertEquals(PricingCampaignService.YENI_IL_2027_END, res.endsAt());
    }

    // two overlapping ACTIVE campaigns -> ConflictException "error.campaign_window_overlap"
    @Test
    void createOverlappingActiveCampaign_throwsConflict() {
        PricingCampaign existing = campaign(UUID.randomUUID(), "black_friday", "BLACK_FRIDAY",
                OffsetDateTime.of(2026, 11, 1, 0, 0, 0, 0, BAKU),
                OffsetDateTime.of(2026, 11, 30, 23, 59, 59, 0, BAKU));
        when(repository.findByCode("bakar_yilaz")).thenReturn(Optional.empty());
        when(repository.findByStatus(PricingCampaignStatus.ACTIVE)).thenReturn(List.of(existing));

        PricingDiscountDto tier = new PricingDiscountDto(3, new BigDecimal("20"), null);
        ConflictException ex = assertThrows(ConflictException.class, () -> service.create(req(
                "bakar_yilaz", "BLACK_FRIDAY",
                OffsetDateTime.of(2026, 11, 15, 0, 0, 0, 0, BAKU),
                OffsetDateTime.of(2026, 12, 15, 0, 0, 0, 0, BAKU),
                40, List.of(tier))));
        assertEquals("error.campaign_window_overlap", ex.getMessage());
    }

    // activate with an overlapping ACTIVE campaign -> ConflictException
    @Test
    void activateOverlappingActiveCampaign_throwsConflict() {
        UUID id = UUID.randomUUID();
        PricingCampaign c = campaign(id, "xmas", "BLACK_FRIDAY",
                OffsetDateTime.of(2026, 12, 1, 0, 0, 0, 0, BAKU),
                OffsetDateTime.of(2026, 12, 25, 0, 0, 0, 0, BAKU));
        PricingCampaign existing = campaign(UUID.randomUUID(), "black_friday", "BLACK_FRIDAY",
                OffsetDateTime.of(2026, 12, 10, 0, 0, 0, 0, BAKU),
                OffsetDateTime.of(2027, 1, 5, 0, 0, 0, 0, BAKU));
        when(repository.findById(id)).thenReturn(Optional.of(c));
        when(repository.findByStatus(PricingCampaignStatus.ACTIVE)).thenReturn(List.of(existing));

        ConflictException ex = assertThrows(ConflictException.class, () -> service.activate(id));
        assertEquals("error.campaign_window_overlap", ex.getMessage());
    }

    @Test
    void hemreylikEndsAndYeniIlStarts_noOverlap_andTimezoneBaku() {
        PricingCampaign hemreylik = campaign(UUID.randomUUID(), "hemreylik_2026", "SEASONAL_SALE",
                OffsetDateTime.of(2026, 12, 1, 0, 0, 0, 0, BAKU),
                OffsetDateTime.of(2026, 12, 31, 23, 59, 59, 0, BAKU));
        when(repository.findByCode("yeni_il_2027")).thenReturn(Optional.empty());
        when(repository.findByStatus(PricingCampaignStatus.ACTIVE)).thenReturn(List.of(hemreylik));
        when(repository.save(any(PricingCampaign.class))).thenAnswer(inv -> inv.getArgument(0));
        when(campaignService.resolveDiscounts(any())).thenReturn(List.of());
        when(campaignService.resolveMaxPercent(any(), any())).thenReturn(40);

        AdminPricingCampaignResponse res = service.create(req(
                "yeni_il_2027", "BLACK_FRIDAY",
                OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, BAKU),
                OffsetDateTime.of(2027, 1, 31, 23, 59, 59, 0, BAKU),
                null, null));

        assertEquals(OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, BAKU), res.startsAt());
        assertEquals(OffsetDateTime.of(2027, 1, 31, 23, 59, 59, 0, BAKU), res.endsAt());
        assertEquals(ZoneOffset.ofHours(4), res.startsAt().getOffset());
        assertEquals(ZoneOffset.ofHours(4), res.endsAt().getOffset());
    }
}
