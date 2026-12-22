package az.fitnest.order.pricingcampaign.dto;

import az.fitnest.order.dto.CheckoutPaymentInfoDto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * v5 checkout response: frozen v2 contract plus the pricing campaign snapshot
 * (code, discount percent and savedAmount) that the Yeni il 2027 flow needs.
 */
public record CheckoutCreateResponseV5(
        String orderId,
        String status,
        BigDecimal amount,
        String currency,
        CheckoutPaymentInfoDto payment,
        boolean campaignApplied,
        UUID campaignId,
        String campaignCode,
        BigDecimal discountPercent,
        BigDecimal savedAmount) {}
