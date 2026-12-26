package az.fitnest.order.event;

import az.fitnest.order.model.entity.Order;
import az.fitnest.order.pricingcampaign.service.PricingCampaignService;
import az.fitnest.order.repository.OrderRepository;
import az.fitnest.order.service.freeze.FreezeFinalizeService;
import az.fitnest.order.service.homegym.HomeGymService;
import az.fitnest.order.service.impl.UserSubscriptionService;
import az.fitnest.order.service.promo.PromoOrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Payment failures free promo reservations; successes redeem pricing campaigns when present.
 */
@ExtendWith(MockitoExtension.class)
class PaymentEventListenerTest {

    @Mock private PromoOrderService promoOrderService;
    @Mock private OrderRepository orderRepository;
    @Mock private PricingCampaignService pricingCampaignService;
    @Mock private UserSubscriptionService userSubscriptionService;
    @Mock private HomeGymService homeGymService;
    @Mock private FreezeFinalizeService freezeFinalizeService;

    private PaymentEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new PaymentEventListener(
                new ObjectMapper(), promoOrderService, orderRepository, pricingCampaignService,
                userSubscriptionService, homeGymService, freezeFinalizeService);
    }

    @Test
    void paymentFailed_releasesReservation() {
        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_FAILED\",\"orderId\":\"ord_1\",\"status\":\"ERROR\"}");

        verify(promoOrderService).releasePromoReservation("ord_1");
        verify(pricingCampaignService, never()).markRedeemed(anyLong(), any(), anyString());
    }

    @Test
    void paymentSucceeded_redeemsFromPayload() {
        UUID campaignId = UUID.fromString("3fa85f64-5717-4562-b3fc-2c963f66afa6");
        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_SUCCEEDED\",\"orderId\":\"ord_1\",\"userId\":9,"
                        + "\"campaignId\":\"" + campaignId + "\"}");

        verify(pricingCampaignService).markRedeemed(eq(9L), eq(campaignId), eq("ord_1"));
        verify(promoOrderService, never()).releasePromoReservation(anyString());
    }

    @Test
    void paymentSucceeded_yeniIl2027SkipsOneShotRedemption() {
        UUID campaignId = UUID.fromString("3fa85f64-5717-4562-b3fc-2c963f66afa6");
        when(pricingCampaignService.isPriceDerivedCampaign(campaignId)).thenReturn(true);

        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_SUCCEEDED\",\"orderId\":\"ord_1\",\"userId\":9,"
                        + "\"campaignId\":\"" + campaignId + "\"}");

        verify(pricingCampaignService, never()).markRedeemed(anyLong(), any(), anyString());
    }

    @Test
    void paymentSucceeded_fallsBackToOrderSnapshot() {
        UUID campaignId = UUID.fromString("3fa85f64-5717-4562-b3fc-2c963f66afa6");
        Order order = Order.builder().orderId("ord_2").userId(5L).pricingCampaignId(campaignId).build();
        when(orderRepository.findById("ord_2")).thenReturn(Optional.of(order));

        listener.consumePaymentEvent("{\"eventType\":\"PAYMENT_SUCCEEDED\",\"orderId\":\"ord_2\"}");

        verify(pricingCampaignService).markRedeemed(eq(5L), eq(campaignId), eq("ord_2"));
    }

    @Test
    void bnplReversed_cancelsItsSubscriptionAndEndsHomeGym() {
        when(userSubscriptionService.cancelForRefundedPurchase("ABB_BNPL", "2830")).thenReturn(List.of(77L));

        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_REVERSED\",\"orderId\":\"2830\",\"provider\":\"ABB_BNPL\"}");

        verify(homeGymService).onRefund(77L);
    }

    @Test
    void otherProviderReversed_endsFreezeOfThePurchasedSubscriptionOnly() {
        when(userSubscriptionService.findPurchasedSubscriptionIds("KAPITAL", "ord_1")).thenReturn(List.of(12L));

        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_REVERSED\",\"orderId\":\"ord_1\",\"userId\":9,\"provider\":\"KAPITAL\"}");

        verify(freezeFinalizeService).terminateActive(12L, "PAYMENT_REFUND_CANCEL");
        verify(userSubscriptionService).revokeCampaignBonusForRefund(12L, null);
        verify(homeGymService).onRefund(12L);
        verify(homeGymService, never()).onRefundForUser(anyLong());
        verify(userSubscriptionService, never()).terminateActiveFreezesForUser(anyLong(), anyString());
        verify(userSubscriptionService, never()).cancelForRefundedPurchase(anyString(), anyString());
    }

    @Test
    void paymentRefunded_withoutLinkedSubscription_doesNothingUserWide() {
        when(userSubscriptionService.findPurchasedSubscriptionIds(null, "ord_1")).thenReturn(List.of());

        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_REFUNDED\",\"orderId\":\"ord_1\",\"userId\":9,\"paymentId\":3,\"amount\":10}");

        verifyNoInteractions(freezeFinalizeService, homeGymService);
        verify(userSubscriptionService, never()).revokeCampaignBonusForRefund(any(), any());
    }

    @Test
    void refundStepFailure_doesNotStopLaterStepsNorBnplCancel() {
        when(userSubscriptionService.findPurchasedSubscriptionIds("ABB_BNPL", "2830")).thenReturn(List.of(77L));
        org.mockito.Mockito.doThrow(new RuntimeException("boom")).when(freezeFinalizeService)
                .terminateActive(77L, "PAYMENT_REFUND_CANCEL");
        when(userSubscriptionService.cancelForRefundedPurchase("ABB_BNPL", "2830")).thenReturn(List.of(77L));

        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_REVERSED\",\"orderId\":\"2830\",\"provider\":\"ABB_BNPL\"}");

        verify(userSubscriptionService).revokeCampaignBonusForRefund(77L, null);
        verify(userSubscriptionService).cancelForRefundedPurchase("ABB_BNPL", "2830");
    }

    @Test
    void paymentSucceeded_redeemsReservedPromo() {
        Order order = Order.builder().orderId("ord_3").userId(5L)
                .promoDiscountAmount(new java.math.BigDecimal("4.00")).build();
        when(orderRepository.findById("ord_3")).thenReturn(Optional.of(order));

        listener.consumePaymentEvent(
                "{\"eventType\":\"PAYMENT_SUCCEEDED\",\"orderId\":\"ord_3\",\"paymentId\":55,\"amount\":\"16.00\"}");

        verify(promoOrderService).redeemPromo("ord_3", "55", new java.math.BigDecimal("20.00"),
                new java.math.BigDecimal("4.00"), new java.math.BigDecimal("16.00"), null, 5L);
    }

    @Test
    void paymentSucceeded_redeemIsDelegatedEachTime_soRedeliveryReliesOnIdempotentRedeem() {
        String msg = "{\"eventType\":\"PAYMENT_SUCCEEDED\",\"orderId\":\"ord_3\",\"paymentId\":55,\"amount\":16}";
        listener.consumePaymentEvent(msg);
        listener.consumePaymentEvent(msg);

        verify(promoOrderService, org.mockito.Mockito.times(2)).redeemPromo(eq("ord_3"), eq("55"), any(), any(), any(), any(), any());
    }

    @Test
    void otherEventTypes_areIgnored() {
        listener.consumePaymentEvent("{\"eventType\":\"CARD_REGISTERED\",\"orderId\":\"ord_1\"}");

        verify(promoOrderService, never()).releasePromoReservation(anyString());
        verify(pricingCampaignService, never()).markRedeemed(anyLong(), any(), anyString());
    }

    @Test
    void malformedPayload_isDiscarded() {
        assertDoesNotThrow(() -> listener.consumePaymentEvent("not-json"));

        verify(promoOrderService, never()).releasePromoReservation(anyString());
    }

    @Test
    void paymentFailedWithoutOrderId_isIgnored() {
        listener.consumePaymentEvent("{\"eventType\":\"PAYMENT_FAILED\"}");

        verify(promoOrderService, never()).releasePromoReservation(anyString());
    }
}
