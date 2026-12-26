package az.fitnest.order.event;

import az.fitnest.order.model.entity.Order;
import az.fitnest.order.pricingcampaign.service.PricingCampaignService;
import az.fitnest.order.repository.OrderRepository;
import az.fitnest.order.service.freeze.FreezeFinalizeService;
import az.fitnest.order.service.homegym.HomeGymService;
import az.fitnest.order.service.impl.UserSubscriptionService;
import az.fitnest.order.service.promo.PromoOrderService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Payment lifecycle hooks for order-backend side effects.
 *
 * <ul>
 *   <li>{@code PAYMENT_FAILED} — release reserved promo grants (existing behavior).</li>
 *   <li>{@code PAYMENT_SUCCEEDED} — mark Black Friday pricing-campaign redemption
 *       (one-shot; refunds do not clear it). Campaign id comes from the order snapshot
 *       or the outbox payload {@code campaignId} when present.</li>
 *   <li>{@code PAYMENT_SUCCEEDED} also redeems the promo grant reserved for the order (idempotent).</li>
 *   <li>{@code PAYMENT_REVERSED} / {@code PAYMENT_REFUNDED} (same payload: userId, paymentId, orderId,
 *       amount) — any provider: the user's active freeze ends, the campaign bonus is revoked and the
 *       home gym is ended. This replaces payment-backend's direct terminateActiveFreeze call.</li>
 *   <li>{@code PAYMENT_REVERSED} — full refund of an ABB BNPL order cancels its subscription
 *       at once (PO decision). Other providers keep it ACTIVE until the paid period ends.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentEventListener {

    public static final String PAYMENT_FAILED = "PAYMENT_FAILED";
    public static final String PAYMENT_SUCCEEDED = "PAYMENT_SUCCEEDED";

    public static final String PAYMENT_REVERSED = "PAYMENT_REVERSED";
    public static final String PAYMENT_REFUNDED = "PAYMENT_REFUNDED";
    static final String REFUND_FREEZE_REASON = "PAYMENT_REFUND_CANCEL";

    static final String PROVIDER_ABB_BNPL = "ABB_BNPL";
    static final String TOPIC_PAYMENT_EVENTS = "payment-events";
    static final String GROUP_ID = "order-payment-events-group";

    private final ObjectMapper objectMapper;
    private final PromoOrderService promoOrderService;
    private final OrderRepository orderRepository;
    private final PricingCampaignService pricingCampaignService;
    private final UserSubscriptionService userSubscriptionService;
    private final HomeGymService homeGymService;
    private final FreezeFinalizeService freezeFinalizeService;

    @KafkaListener(topics = TOPIC_PAYMENT_EVENTS, groupId = GROUP_ID)
    public void consumePaymentEvent(String message) {
        Map<String, Object> event;
        try {
            event = objectMapper.readValue(message, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            // Malformed payloads cannot succeed on retry; keep the consumer healthy.
            log.error("Discarding malformed payment event: {}", message, e);
            return;
        }

        String eventType = stringValue(event.get("eventType"));
        String orderId = stringValue(event.get("orderId"));
        if (orderId == null || orderId.isBlank()) {
            log.warn("Ignoring payment event without orderId: {}", message);
            return;
        }

        if (PAYMENT_FAILED.equals(eventType)) {
            // Database failures propagate so the container retries instead of losing the release.
            promoOrderService.releasePromoReservation(orderId);
            return;
        }

        if (PAYMENT_SUCCEEDED.equals(eventType)) {
            redeemPromoIfPresent(event, orderId);
            redeemPricingCampaignIfPresent(event, orderId);
            return;
        }

        if (PAYMENT_REVERSED.equals(eventType) || PAYMENT_REFUNDED.equals(eventType)) {
            endFreezeOnRefund(stringValue(event.get("provider")), orderId);
        }
        if (PAYMENT_REVERSED.equals(eventType)
                && PROVIDER_ABB_BNPL.equals(stringValue(event.get("provider")))) {
            cancelRefundedSubscription(orderId);
        }
    }

    /**
     * Acts only on the subscription(s) bought with the refunded payment order. Every step is idempotent
     * (no active freeze / bonus already revoked / no active home gym), so a redelivered event is harmless.
     * A failure in one step is logged and does not stop the next step nor the BNPL cancellation.
     */
    private void endFreezeOnRefund(String provider, String orderId) {
        List<Long> ids = userSubscriptionService.findPurchasedSubscriptionIds(provider, orderId);
        if (ids.isEmpty()) {
            log.warn("Refunded order {} has no linked subscription; end its freeze/bonus/home gym manually", orderId);
            return;
        }
        for (Long id : ids) {
            // Freeze first: it runs in its own transaction and locks the subscription row.
            runStep("terminate freeze", id, () -> freezeFinalizeService.terminateActive(id, REFUND_FREEZE_REASON));
            runStep("revoke campaign bonus", id, () -> userSubscriptionService.revokeCampaignBonusForRefund(id, null));
            runStep("end home gym", id, () -> homeGymService.onRefund(id));
        }
    }

    private void runStep(String step, Long subscriptionId, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.error("Refund step '{}' failed for subscription {}", step, subscriptionId, e);
        }
    }

    /** Promo grants are reserved at checkout; only a successful payment may consume them. */
    private void redeemPromoIfPresent(Map<String, Object> event, String orderId) {
        Order order = orderRepository.findById(orderId).orElse(null);
        BigDecimal finalAmount = event.get("amount") == null ? null : parseDecimal(event.get("amount"));
        if (finalAmount == null && order != null) {
            finalAmount = order.getAmount();
        }
        BigDecimal discount = order != null && order.getPromoDiscountAmount() != null
                ? order.getPromoDiscountAmount() : BigDecimal.ZERO;
        BigDecimal base = finalAmount == null ? null : finalAmount.add(discount);
        promoOrderService.redeemPromo(orderId, stringValue(event.get("paymentId")), base, discount, finalAmount,
                order == null ? null : order.getPromoCampaignId(), order == null ? null : order.getUserId());
    }

    private static BigDecimal parseDecimal(Object value) {
        try {
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void cancelRefundedSubscription(String orderId) {
        List<Long> ids = userSubscriptionService.cancelForRefundedPurchase(PROVIDER_ABB_BNPL, orderId);
        if (ids.isEmpty()) {
            // Bought before the order id was stored on subscriptions: an admin must cancel it.
            log.warn("Refunded ABB BNPL order {} has no linked subscription; cancel it manually", orderId);
        }
        ids.forEach(homeGymService::onRefund);
    }

    private void redeemPricingCampaignIfPresent(Map<String, Object> event, String orderId) {
        UUID campaignId = parseUuid(stringValue(event.get("campaignId")));
        Long userId = parseLong(event.get("userId"));
        if (campaignId == null || userId == null) {
            Order order = orderRepository.findById(orderId).orElse(null);
            if (order != null) {
                if (campaignId == null) {
                    campaignId = order.getPricingCampaignId();
                }
                if (userId == null) {
                    userId = order.getUserId();
                }
            }
        }
        if (campaignId == null || userId == null) {
            return;
        }
        // Price-derived campaigns (e.g. Yeni il 2027) have no separate "used once" record:
        // eligibility comes from the subscription effective end date.
        if (pricingCampaignService.isPriceDerivedCampaign(campaignId)) {
            return;
        }
        pricingCampaignService.markRedeemed(userId, campaignId, orderId);
        log.info("Pricing campaign {} redeemed for user {} order {}", campaignId, userId, orderId);
    }

    private static String stringValue(Object value) {
        return value == null ? null : value.toString().trim();
    }

    private static Long parseLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        String s = stringValue(value);
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
