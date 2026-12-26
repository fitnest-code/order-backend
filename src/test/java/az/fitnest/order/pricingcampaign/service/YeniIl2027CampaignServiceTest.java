package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.model.entity.SubscriptionFreeze;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.enums.FreezeStatus;
import az.fitnest.order.pricingcampaign.dto.ActivePricingCampaignDto;
import az.fitnest.order.pricingcampaign.dto.PricingDiscountDto;
import az.fitnest.order.pricingcampaign.dto.PricingDto;
import az.fitnest.order.pricingcampaign.dto.SubscriptionHomeStateDto;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignStatus;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRedemptionRepository;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRepository;
import az.fitnest.order.repository.SubscriptionFreezeRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import az.fitnest.order.repository.promo.PromoCampaignRepository;
import az.fitnest.order.repository.promo.PromoGrantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Yeni il 2027 (01–31.01.2027, Asia/Baku): eligibility, Baku cutoff, derived %, countdown, 1-month exclusion. */
@ExtendWith(MockitoExtension.class)
class YeniIl2027CampaignServiceTest {

    private static final long USER = 42L;
    private static final OffsetDateTime BAKU_START =
            OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneOffset.ofHours(4));
    private static final OffsetDateTime BAKU_END =
            OffsetDateTime.of(2027, 1, 31, 23, 59, 59, 0, ZoneOffset.ofHours(4));

    @Mock PricingCampaignRepository campaignRepository;
    @Mock PricingCampaignRedemptionRepository redemptionRepository;
    @Mock SubscriptionRepository subscriptionRepository;
    @Mock SubscriptionFreezeRepository subscriptionFreezeRepository;
    @Mock SubscriptionPackageRepository packageRepository;
    @Mock PromoCampaignRepository promoCampaignRepository;
    @Mock PromoGrantRepository promoGrantRepository;
    @InjectMocks PricingCampaignService service;

    private PricingCampaign campaign;

    @BeforeEach
    void setUp() {
        campaign = new PricingCampaign();
        campaign.setId(UUID.randomUUID());
        campaign.setCode(PricingCampaignService.YENI_IL_2027_CODE);
        campaign.setStatus(PricingCampaignStatus.ACTIVE);
        OffsetDateTime now = OffsetDateTime.now();
        campaign.setStartsAt(now.minusDays(1));
        campaign.setEndsAt(now.plusDays(5));
        campaign.setMaxPercent(40);
        lenient().when(campaignRepository.findByStatus(PricingCampaignStatus.ACTIVE))
                .thenReturn(List.of(campaign));
        lenient().when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of());
        lenient().when(subscriptionRepository.existsByUserIdAndStatusIn(eq(USER), any())).thenReturn(false);
        lenient().when(packageRepository.findByIsActiveTrueWithOptions()).thenReturn(List.of());
    }

    private static Subscription sub(String status, LocalDateTime endAt) {
        Subscription s = new Subscription();
        s.setSubscriptionId(7L);
        s.setUserId(USER);
        s.setStatus(status);
        s.setEndAt(endAt);
        return s;
    }

    private static PackageOption option(int months, String standard, String permanentDiscounted,
                                        String campaignDiscounted, OffsetDateTime start, OffsetDateTime end) {
        PackageOption o = new PackageOption();
        o.setDurationMonths(months);
        o.setPriceStandard(new BigDecimal(standard));
        o.setPriceDiscounted(permanentDiscounted == null ? null : new BigDecimal(permanentDiscounted));
        o.setCampaignPriceDiscounted(campaignDiscounted == null ? null : new BigDecimal(campaignDiscounted));
        o.setDiscountStartAt(start);
        o.setDiscountEndAt(end);
        return o;
    }

    @Test
    void noSubscription_isEligible() {
        assertTrue(service.isEligibleForCampaign(campaign, USER));
        assertTrue(service.applicableCampaign(USER).isPresent());
        assertEquals(campaign.getId(), service.findActiveForUser(USER).orElseThrow().id());
        assertFalse(service.findActiveForUser(USER).orElseThrow().usedByUser());
        assertTrue(service.findActiveForUser(USER).orElseThrow().nextPurchaseOffer().available());
    }

    @Test
    void yeniIlCampaignDisplayTypeIsBlackFriday() {
        // SCRUM-324: the Yeni il 2027 campaign (code-based) is presented with the
        // legacy BLACK_FRIDAY type regardless of the stored type value.
        ActivePricingCampaignDto dto = service.findActiveForUser(USER).orElseThrow();
        assertEquals("BLACK_FRIDAY", dto.type());
    }

    @Test
    void expiredSubscription_isEligible() {
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("EXPIRED", LocalDateTime.of(2027, 3, 15, 12, 0))));

        assertTrue(service.isEligibleForCampaign(campaign, USER));
    }

    @Test
    void activeEndingBeforeCutoff_isEligible() {
        campaign.setStartsAt(BAKU_START);
        campaign.setEndsAt(BAKU_END);
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("ACTIVE", LocalDateTime.of(2027, 1, 31, 23, 59, 58))));

        assertTrue(service.isEligibleForCampaign(campaign, USER));
    }

    @Test
    void activeEndingAtExactCutoff_isEligible() {
        campaign.setStartsAt(BAKU_START);
        campaign.setEndsAt(BAKU_END);
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("ACTIVE", LocalDateTime.of(2027, 1, 31, 23, 59, 59))));

        assertTrue(service.isEligibleForCampaign(campaign, USER));
    }

    @Test
    void activeEndingAfterCutoff_isNotEligibleAndCampaignIsHidden() {
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("ACTIVE", LocalDateTime.of(2027, 2, 1, 0, 0, 0))));

        assertFalse(service.isEligibleForCampaign(campaign, USER));
        assertTrue(service.applicableCampaign(USER).isEmpty());
        assertTrue(service.findActiveForUser(USER).isEmpty());
    }

    @Test
    void frozenUsesExtendedEndDate() {
        // endAt before cutoff, but active freeze extends it past cutoff -> not eligible.
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("FROZEN", LocalDateTime.of(2026, 12, 20, 10, 0))));
        SubscriptionFreeze freeze = SubscriptionFreeze.builder()
                .subscriptionId(7L).userId(USER).status(FreezeStatus.ACTIVE)
                .requestedDays(60)
                .expiryBefore(LocalDateTime.of(2026, 12, 20, 10, 0))
                .startAt(LocalDateTime.of(2026, 12, 20, 10, 0))
                .planEndAt(LocalDateTime.of(2027, 2, 20, 10, 0))
                .build();
        when(subscriptionFreezeRepository.findBySubscriptionIdAndStatus(7L, FreezeStatus.ACTIVE))
                .thenReturn(Optional.of(freeze));

        assertFalse(service.isEligibleForCampaign(campaign, USER));
    }

    @Test
    void frozenWithExtendedEndBeforeCutoff_isEligible() {
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("FROZEN", LocalDateTime.of(2026, 12, 20, 10, 0))));
        SubscriptionFreeze freeze = SubscriptionFreeze.builder()
                .subscriptionId(7L).userId(USER).status(FreezeStatus.ACTIVE)
                .requestedDays(10)
                .expiryBefore(LocalDateTime.of(2026, 12, 20, 10, 0))
                .startAt(LocalDateTime.of(2026, 12, 20, 10, 0))
                .planEndAt(LocalDateTime.of(2027, 1, 1, 10, 0))
                .build();
        when(subscriptionFreezeRepository.findBySubscriptionIdAndStatus(7L, FreezeStatus.ACTIVE))
                .thenReturn(Optional.of(freeze));

        assertTrue(service.isEligibleForCampaign(campaign, USER));
    }

    @Test
    void derivedPercentFromAdminSetCampaignPrice_ignoresPermanentDiscount() {
        OffsetDateTime from = OffsetDateTime.now().minusDays(1);
        OffsetDateTime to = OffsetDateTime.now().plusDays(5);
        campaign.setStartsAt(from);
        campaign.setEndsAt(to);
        PackageOption three = option(3, "1000.00", "850.00", "800.00", from, to);
        PackageOption six = option(6, "1000.00", "850.00", "700.00", from, to);
        PackageOption twelve = option(12, "1000.00", "850.00", "600.00", from, to);

        PricingDto p3 = service.computePricing(three, campaign, USER);
        PricingDto p6 = service.computePricing(six, campaign, USER);
        PricingDto p12 = service.computePricing(twelve, campaign, USER);

        assertEquals(0, new BigDecimal("20").compareTo(p3.discountPercent()));
        assertEquals(new BigDecimal("800.00"), p3.finalPrice());
        assertEquals(new BigDecimal("200.00"), p3.savedAmount());
        assertEquals(0, new BigDecimal("30").compareTo(p6.discountPercent()));
        assertEquals(new BigDecimal("700.00"), p6.finalPrice());
        assertEquals(0, new BigDecimal("40").compareTo(p12.discountPercent()));
        assertEquals(new BigDecimal("600.00"), p12.finalPrice());
    }

    @Test
    void oneMonthIsExcludedFromCampaign() {
        PackageOption one = option(1, "300.00", null, "240.00", BAKU_START, BAKU_END);

        assertNull(service.resolveDiscountedPrice(one, campaign, USER, BAKU_START.plusDays(1)));
        PricingDto p = service.computePricing(one, campaign, USER);
        assertFalse(p.campaignApplied());
        assertEquals(new BigDecimal("300.00"), p.finalPrice());
        assertEquals(0, BigDecimal.ZERO.compareTo(p.savedAmount()));
    }

    @Test
    void windowBoundariesInBakuTime() {
        campaign.setStartsAt(BAKU_START);
        campaign.setEndsAt(BAKU_END);
        PackageOption three = option(3, "1000.00", null, "800.00", BAKU_START, BAKU_END);

        assertNull(service.resolveDiscountedPrice(three, campaign, USER, BAKU_START.minusNanos(1)));
        assertEquals(new BigDecimal("800.00"),
                service.resolveDiscountedPrice(three, campaign, USER, BAKU_START));
        assertEquals(new BigDecimal("800.00"),
                service.resolveDiscountedPrice(three, campaign, USER, BAKU_END));
        assertNull(service.resolveDiscountedPrice(three, campaign, USER, BAKU_END.plusNanos(1)));

        PackageOption tooEarlyOption = option(3, "1000.00", null, "800.00",
                BAKU_START.plusDays(1), BAKU_END);
        assertNull(service.resolveDiscountedPrice(tooEarlyOption, campaign, USER, BAKU_START));
    }

    @Test
    void ineligibleUserGetsNoCampaignPrice() {
        campaign.setStartsAt(BAKU_START);
        campaign.setEndsAt(BAKU_END);
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("ACTIVE", LocalDateTime.of(2027, 3, 1, 0, 0))));
        PackageOption three = option(3, "1000.00", null, "800.00", BAKU_START, BAKU_END);

        assertNull(service.resolveDiscountedPrice(three, campaign, USER, BAKU_START.plusDays(1)));
        assertFalse(service.computePricing(three, campaign, USER).campaignApplied());
    }

    @Test
    void resolveDiscountsDerivesTiersFromActiveOptions() {
        SubscriptionPackage pkg = new SubscriptionPackage();
        pkg.setId(1L);
        PackageOption o3 = new PackageOption();
        o3.setDurationMonths(3);
        o3.setPriceStandard(new BigDecimal("1000.00"));
        o3.setCampaignPriceDiscounted(new BigDecimal("800.00"));
        o3.setIsActive(true);
        PackageOption o6 = new PackageOption();
        o6.setDurationMonths(6);
        o6.setPriceStandard(new BigDecimal("1000.00"));
        o6.setCampaignPriceDiscounted(new BigDecimal("700.00"));
        o6.setIsActive(true);
        PackageOption o12 = new PackageOption();
        o12.setDurationMonths(12);
        o12.setPriceStandard(new BigDecimal("1000.00"));
        o12.setCampaignPriceDiscounted(new BigDecimal("600.00"));
        o12.setIsActive(true);
        pkg.setOptions(Set.of(o3, o6, o12));
        when(packageRepository.findByIsActiveTrueWithOptions()).thenReturn(List.of(pkg));

        List<PricingDiscountDto> tiers = service.resolveDiscounts(campaign);
        assertEquals(3, tiers.size());
        assertEquals(3, tiers.get(0).months());
        assertEquals(0, new BigDecimal("20").compareTo(tiers.get(0).percent()));
        assertEquals(6, tiers.get(1).months());
        assertEquals(0, new BigDecimal("30").compareTo(tiers.get(1).percent()));
        assertEquals(12, tiers.get(2).months());
        assertEquals(0, new BigDecimal("40").compareTo(tiers.get(2).percent()));
        assertEquals(Integer.valueOf(40), service.resolveMaxPercent(campaign));
    }

    @Test
    void showCountdownOnlyInLast7DaysForEligibleUsers() {
        OffsetDateTime now = OffsetDateTime.now();
        campaign.setStartsAt(now.minusDays(10));
        campaign.setEndsAt(now.plusDays(6));
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of());

        ActivePricingCampaignDto dto = service.findActiveForUser(USER).orElseThrow();
        assertTrue(dto.eligible());
        assertTrue(dto.showCountdown());
        assertTrue(service.homeState(USER, "az").showCountdown());

        // Ineligible user in the last 7 days never sees the countdown.
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(
                sub("ACTIVE", LocalDateTime.of(2027, 5, 1, 0, 0))));
        assertFalse(service.homeState(USER, "az").showCountdown());

        // More than 7 days before the end: no countdown, even for eligible users.
        campaign.setEndsAt(now.plusDays(8));
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of());
        SubscriptionHomeStateDto home = service.homeState(USER, "az");
        assertNotNull(home.campaign());
        assertFalse(home.showCountdown());
    }

    @Test
    void isYeniIlCampaignById() {
        when(campaignRepository.findById(campaign.getId())).thenReturn(Optional.of(campaign));
        assertTrue(service.isYeniIlCampaign(campaign.getId()));

        PricingCampaign other = new PricingCampaign();
        other.setId(UUID.randomUUID());
        other.setCode("bf_2026");
        when(campaignRepository.findById(other.getId())).thenReturn(Optional.of(other));
        assertFalse(service.isYeniIlCampaign(other.getId()));
        assertFalse(service.isYeniIlCampaign((UUID) null));
    }
}
