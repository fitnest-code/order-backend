package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.dto.epoint.EpointPaymentRequest;
import az.fitnest.order.dto.epoint.EpointResponse;
import az.fitnest.order.grpc.PaymentGrpcClient;
import az.fitnest.order.model.entity.Order;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.pricingcampaign.dto.CheckoutCreateRequestV4;
import az.fitnest.order.pricingcampaign.dto.CheckoutCreateResponseV5;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignStatus;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRedemptionRepository;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRepository;
import az.fitnest.order.repository.OrderRepository;
import az.fitnest.order.repository.SubscriptionFreezeRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import az.fitnest.order.repository.promo.PromoCampaignRepository;
import az.fitnest.order.repository.promo.PromoGrantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.jdbc.core.JdbcTemplate;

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

/** Yeni il 2027 checkout: server-side recheck, discount-before-FitCoin, v5 discount snapshot, rail parity. */
@ExtendWith(MockitoExtension.class)
class PricingCheckoutServiceYeniIlTest {

    private static final long USER = 42L;
    private static final long PACKAGE_ID = 4L;
    private static final long OPTION_ID = 102L;
    private static final BigDecimal LIST_PRICE = new BigDecimal("1000.00");
    private static final BigDecimal CAMPAIGN_PRICE = new BigDecimal("600.00");
    private static final BigDecimal SAVED = new BigDecimal("400.00");
    private static final OffsetDateTime BAKU_START =
            OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneOffset.ofHours(4));
    private static final OffsetDateTime BAKU_END =
            OffsetDateTime.of(2027, 1, 31, 23, 59, 59, 0, ZoneOffset.ofHours(4));

    @Mock SubscriptionPackageRepository packageRepository;
    @Mock OrderRepository orderRepository;
    @Mock PaymentGrpcClient paymentGrpcClient;
    @Mock SubscriptionRepository subscriptionRepository;
    @Mock PricingCampaignRepository campaignRepository;
    @Mock PricingCampaignRedemptionRepository redemptionRepository;
    @Mock SubscriptionFreezeRepository subscriptionFreezeRepository;
    @Mock PromoCampaignRepository promoCampaignRepository;
    @Mock PromoGrantRepository promoGrantRepository;
    @Mock JdbcTemplate jdbcTemplate;

    private PricingCampaign campaign;
    private PricingCheckoutService service;

    @BeforeEach
    void setUp() {
        PricingCampaignService campaignService = new PricingCampaignService(campaignRepository,
                redemptionRepository, subscriptionRepository, subscriptionFreezeRepository, packageRepository,
                promoCampaignRepository, promoGrantRepository);
        service = new PricingCheckoutService(packageRepository, orderRepository, paymentGrpcClient,
                campaignService, subscriptionRepository, jdbcTemplate);

        campaign = new PricingCampaign();
        campaign.setId(UUID.randomUUID());
        campaign.setCode(PricingCampaignService.YENI_IL_2027_CODE);
        campaign.setStatus(PricingCampaignStatus.ACTIVE);
        OffsetDateTime now = OffsetDateTime.now();
        campaign.setStartsAt(now.minusDays(1));
        campaign.setEndsAt(now.plusDays(5));
        campaign.setMaxPercent(40);

        SubscriptionPackage pkg = new SubscriptionPackage();
        pkg.setId(PACKAGE_ID);
        pkg.setName("Premium");
        pkg.setCurrency("AZN");
        pkg.setIsActive(true);
        PackageOption option = new PackageOption();
        option.setId(OPTION_ID);
        option.setDurationMonths(12);
        option.setPriceStandard(LIST_PRICE);
        option.setCampaignPriceDiscounted(CAMPAIGN_PRICE);
        option.setDiscountStartAt(now.minusDays(1));
        option.setDiscountEndAt(now.plusDays(5));
        pkg.setOptions(Set.of(option));

        lenient().when(campaignRepository.findByStatus(PricingCampaignStatus.ACTIVE))
                .thenReturn(List.of(campaign));
        lenient().when(packageRepository.findById(PACKAGE_ID)).thenReturn(Optional.of(pkg));
        lenient().when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of());
        lenient().when(subscriptionRepository.existsByUserIdAndStatusIn(anyLong(), anyList())).thenReturn(false);
        lenient().when(paymentGrpcClient.initiatePayment(any())).thenReturn(
                EpointResponse.builder().status("success").redirect_url("https://bank/pay").build());
    }

    private static CheckoutCreateRequestV4 req(BigDecimal expected, Boolean useFitCoin,
                                               String paymentType, String provider, Integer months, String cardId) {
        return new CheckoutCreateRequestV4(PACKAGE_ID, OPTION_ID, useFitCoin, 0, expected,
                paymentType, provider, months, cardId);
    }

    @Test
    void previewWithFitCoinOffReportsTheBalanceWithoutUsingIt() {
        when(paymentGrpcClient.getCoinWallet(USER)).thenReturn(
                new az.fitnest.order.grpc.PaymentGrpcClient.CoinWalletSnapshot(
                        new BigDecimal("30"), new BigDecimal("1.50"), null));

        var res = service.preview(USER, new az.fitnest.order.pricingcampaign.dto.CheckoutPreviewRequestV2(PACKAGE_ID, OPTION_ID, false));

        assertFalse(res.fitCoin().used());
        assertEquals(new BigDecimal("30"), res.fitCoin().balanceCoins());
        assertEquals(new BigDecimal("1.50"), res.fitCoin().balanceAmount());
        assertEquals(BigDecimal.ZERO, res.fitCoin().usedAmount());
        assertEquals(0, new BigDecimal("600").compareTo(res.total()));
    }

    @Test
    void discountAppliedBeforeFitCoinAndSnapshotReturnedInV5() {
        when(paymentGrpcClient.getCoinWallet(USER)).thenReturn(
                new az.fitnest.order.grpc.PaymentGrpcClient.CoinWalletSnapshot(
                        new BigDecimal("1000.00"), new BigDecimal("200.00"), null));

        CheckoutCreateResponseV5 res = service.createV5(USER, req(new BigDecimal("400.00"), true,
                "CARD", null, null, null));

        assertEquals(new BigDecimal("400.00"), res.amount(), "campaign discount first, then FitCoin");
        assertEquals(PricingCampaignService.YENI_IL_2027_CODE, res.campaignCode());
        assertEquals(0, new BigDecimal("40").compareTo(res.discountPercent()));
        assertEquals(SAVED, res.savedAmount(), "savedAmount is the campaign discount, not FitCoin");
        assertTrue(res.campaignApplied());
        assertEquals(campaign.getId(), res.campaignId());

        ArgumentCaptor<EpointPaymentRequest> sent = ArgumentCaptor.forClass(EpointPaymentRequest.class);
        verify(paymentGrpcClient).initiatePayment(sent.capture());
        assertEquals(400.00, sent.getValue().amount());
        assertEquals(1000.0, sent.getValue().coinsUsed());
        assertTrue(String.valueOf(sent.getValue().other_attr().get(0)).contains("campaignCode:yeni_il_2027"));

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).saveAndFlush(saved.capture());
        assertEquals(PricingCampaignService.YENI_IL_2027_CODE, saved.getValue().getPricingCampaignCode());
        assertEquals(SAVED, saved.getValue().getPricingDiscountAmount());
        assertEquals(0, new BigDecimal("40").compareTo(saved.getValue().getPricingDiscountPercent()));
    }

    @Test
    void ineligibleSubscriberIsRecheckedAtCheckoutAndPaysListPrice() {
        Subscription active = new Subscription();
        active.setSubscriptionId(1L);
        active.setUserId(USER);
        active.setStatus("ACTIVE");
        active.setEndAt(LocalDateTime.of(2027, 3, 1, 0, 0));
        when(subscriptionRepository.findByUserId(USER)).thenReturn(List.of(active));

        CheckoutCreateResponseV5 res = service.createV5(USER, req(LIST_PRICE, false,
                "CARD", null, null, null));

        assertEquals(LIST_PRICE, res.amount());
        assertFalse(res.campaignApplied());
        assertNull(res.campaignCode());
        assertEquals(BigDecimal.ZERO, res.savedAmount());
        ArgumentCaptor<EpointPaymentRequest> sent = ArgumentCaptor.forClass(EpointPaymentRequest.class);
        verify(paymentGrpcClient).initiatePayment(sent.capture());
        assertFalse(String.valueOf(sent.getValue().other_attr().get(0)).contains("campaignCode:"));
    }

    @Test
    void outsideCampaignWindowGetsNoDiscount() {
        campaign.setEndsAt(OffsetDateTime.now().minusDays(1));

        CheckoutCreateResponseV5 res = service.createV5(USER, req(LIST_PRICE, false,
                "CARD", null, null, null));

        assertEquals(LIST_PRICE, res.amount());
        assertFalse(res.campaignApplied());
        assertNull(res.campaignCode());
    }

    @ParameterizedTest
    @CsvSource({
            "CARD,,",
            "KAPITAL,,",
            "INSTALLMENT,TAMKART,6",
            "INSTALLMENT,BOLKART,3",
            "INSTALLMENT,KAPITAL,12",
            "APPLE_PAY,,",
            "GOOGLE_PAY,,",
            "SAVED_CARD,,"
    })
    void everyRailChargesTheSameFinalAmount(String paymentType, String provider, Integer months) {
        CheckoutCreateResponseV5 res = service.createV5(USER, req(CAMPAIGN_PRICE, false,
                paymentType, provider, months, "card-1"));

        assertEquals(CAMPAIGN_PRICE, res.amount());
        assertEquals(PricingCampaignService.YENI_IL_2027_CODE, res.campaignCode());
        assertEquals(SAVED, res.savedAmount());
    }
    // Code change: Removed catch-and-continue around pg_advisory_xact_lock in
    // PricingCheckoutService.createInternal(). Exceptions from jdbcTemplate.execute()
    // now propagate and cause @Transactional rollback, ensuring no checkout proceeds
    // without acquiring the user-level advisory lock.
}
