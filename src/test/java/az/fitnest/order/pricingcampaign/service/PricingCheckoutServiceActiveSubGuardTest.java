package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.dto.epoint.EpointResponse;
import az.fitnest.order.exception.ConflictException;
import az.fitnest.order.grpc.PaymentGrpcClient;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.pricingcampaign.dto.CheckoutCreateRequestV3;
import az.fitnest.order.pricingcampaign.dto.CheckoutCreateResponseV2;
import az.fitnest.order.pricingcampaign.dto.PricingDto;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.repository.OrderRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Verifies the duplicate-active-subscription guard in PricingCheckoutService.createInternal().
 *
 * Cases:
 *  1. ACTIVE sub + no campaign  → ConflictException
 *  2. FROZEN sub + no campaign  → ConflictException
 *  3. ACTIVE sub + campaign active + no PENDING → allowed (BF nextPurchaseOffer)
 *  4. ACTIVE sub + campaign active + PENDING exists → ConflictException
 *  5. No active sub             → allowed (normal path)
 *  6. ACTIVE sub that has ENDED (before cutoff) → allowed (SCRUM-324 bypass)
 */
@ExtendWith(MockitoExtension.class)
class PricingCheckoutServiceActiveSubGuardTest {

    private static final Long   USER_ID    = 42L;
    private static final Long   PKG_ID     = 4L;
    private static final Long   OPT_ID     = 102L;
    private static final BigDecimal PRICE  = new BigDecimal("1890.00");

    @Mock SubscriptionPackageRepository packageRepository;
    @Mock OrderRepository               orderRepository;
    @Mock PaymentGrpcClient             paymentGrpcClient;
    @Mock PricingCampaignService        campaignService;
    @Mock SubscriptionRepository        subscriptionRepository;
    @Mock JdbcTemplate                  jdbcTemplate;
    @InjectMocks PricingCheckoutService service;

    @BeforeEach
    void setUp() {
        SubscriptionPackage pkg = new SubscriptionPackage();
        pkg.setId(PKG_ID);
        pkg.setName("Premium");
        pkg.setCurrency("AZN");
        pkg.setIsActive(true);
        PackageOption option = new PackageOption();
        option.setId(OPT_ID);
        option.setDurationMonths(12);
        option.setPriceStandard(new BigDecimal("2700.00"));
        pkg.setOptions(Set.of(option));

        lenient().when(campaignService.isEligibleBySubscriptionEnd(USER_ID)).thenReturn(false);

        lenient().when(packageRepository.findById(PKG_ID)).thenReturn(Optional.of(pkg));
        lenient().when(campaignService.computePricing(any(), anyInt(), nullable(PricingCampaign.class), nullable(Long.class)))
                .thenReturn(new PricingDto(
                        new BigDecimal("2700.00"), PRICE, new BigDecimal("810.00"),
                        new BigDecimal("30"), new BigDecimal("157.50"), new BigDecimal("225.00"),
                        true, UUID.randomUUID()));
        lenient().when(paymentGrpcClient.initiatePayment(any()))
                .thenReturn(EpointResponse.builder().status("success").redirect_url("https://bank/pay").build());
    }

    private CheckoutCreateRequestV3 req() {
        return new CheckoutCreateRequestV3(PKG_ID, OPT_ID, false, null, PRICE, "CARD", null, null, null);
    }

    // ── Case 1: ACTIVE sub, no campaign ───────────────────────────────────────
    @Test
    void activeSub_noCampaign_throwsConflict() {
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("ACTIVE", "FROZEN")))
                .thenReturn(true);
        when(campaignService.applicableCampaign(USER_ID)).thenReturn(Optional.empty());

        ConflictException ex = assertThrows(ConflictException.class,
                () -> service.createV3(USER_ID, req()));
        // Message key must match the one the message properties define.
        assert ex.getMessage().contains("error.active_subscription_exists");
    }

    // ── Case 2: FROZEN sub, no campaign ───────────────────────────────────────
    @Test
    void frozenSub_noCampaign_throwsConflict() {
        // existsByUserIdAndStatusIn(ACTIVE|FROZEN) returns true for frozen subs too.
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("ACTIVE", "FROZEN")))
                .thenReturn(true);
        when(campaignService.applicableCampaign(USER_ID)).thenReturn(Optional.empty());

        assertThrows(ConflictException.class, () -> service.createV3(USER_ID, req()));
    }

    // ── Case 3: ACTIVE sub + campaign active + no PENDING → BF queuing allowed ─
    @Test
    void activeSub_campaignActive_noPending_allowed() {
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("ACTIVE", "FROZEN")))
                .thenReturn(true);
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("PENDING")))
                .thenReturn(false);
        PricingCampaign campaign = mock(PricingCampaign.class);
        when(campaignService.applicableCampaign(USER_ID)).thenReturn(Optional.of(campaign));

        // Should NOT throw — BF nextPurchaseOffer path
        assertDoesNotThrow(() -> service.createV3(USER_ID, req()));
    }

    // ── Case 4: ACTIVE sub + campaign active + PENDING exists → still blocked ──
    @Test
    void activeSub_campaignActive_pendingExists_throwsConflict() {
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("ACTIVE", "FROZEN")))
                .thenReturn(true);
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("PENDING")))
                .thenReturn(true);   // already queued one
        PricingCampaign campaign = mock(PricingCampaign.class);
        when(campaignService.applicableCampaign(USER_ID)).thenReturn(Optional.of(campaign));

        assertThrows(ConflictException.class, () -> service.createV3(USER_ID, req()));
    }

    // ── Case 5: No active sub → normal happy path ─────────────────────────────
    @Test
    void noActiveSub_allowed() {
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("ACTIVE", "FROZEN")))
                .thenReturn(false);

        // Should reach payment initiation and return a pending_payment result
        CheckoutCreateResponseV2 res = assertDoesNotThrow(() -> service.createV3(USER_ID, req()));
        assert "pending_payment".equals(res.status());
    }

    // ── Case 6: ACTIVE sub that has ENDED (before cutoff) → bypass of active_subscription_exists ──
    @Test
    void activeSubButEndedBeforeCutoff_isAllowed() {
        when(subscriptionRepository.existsByUserIdAndStatusIn(USER_ID, List.of("ACTIVE", "FROZEN")))
                .thenReturn(true);
        when(campaignService.isEligibleBySubscriptionEnd(USER_ID)).thenReturn(true);

        // Must NOT throw ConflictException: the subscription ended before the
        // Yeni il 2027 cutoff, so the user is eligible and may purchase.
        CheckoutCreateResponseV2 res = assertDoesNotThrow(() -> service.createV3(USER_ID, req()));
        assert "pending_payment".equals(res.status());
    }
}
