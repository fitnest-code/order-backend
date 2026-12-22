package az.fitnest.order.pricingcampaign.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Admin report for a pricing campaign code: successful purchases and the discount given on them. */
public record CampaignReportV2Response(
        String campaignCode,
        long purchaseCount,
        BigDecimal totalDiscountAmount,
        BigDecimal totalPaidAmount,
        LocalDate dateFrom,
        LocalDate dateTo) {}
