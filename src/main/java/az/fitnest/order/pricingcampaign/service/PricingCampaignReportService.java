package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.exception.BadRequestException;
import az.fitnest.order.pricingcampaign.dto.CampaignReportV2Response;
import az.fitnest.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class PricingCampaignReportService {

    private static final int MAX_CODE_LENGTH = 64;

    private final OrderRepository orderRepository;

    @Transactional(readOnly = true)
    public CampaignReportV2Response report(String campaignCode, LocalDate dateFrom, LocalDate dateTo) {
        String code = campaignCode == null ? "" : campaignCode.trim();
        if (code.isEmpty() || code.length() > MAX_CODE_LENGTH) {
            throw new BadRequestException("error.invalid_campaign_code");
        }
        LocalDate from = dateFrom;
        LocalDate to = dateTo;
        if (from != null && to != null && from.isAfter(to)) {
            LocalDate swap = from;
            from = to;
            to = swap;
        }
        LocalDateTime start = from != null ? from.atStartOfDay() : null;
        LocalDateTime end = to != null ? to.plusDays(1).atStartOfDay() : null;

        Object[] totals = orderRepository.campaignTotals(code, start, end);
        long purchases = totals[0] instanceof Number n ? n.longValue() : 0L;
        return new CampaignReportV2Response(
                code,
                purchases,
                money(totals[1]),
                money(totals[2]),
                from,
                to);
    }

    private static BigDecimal money(Object value) {
        BigDecimal amount = value instanceof BigDecimal bd ? bd
                : value instanceof Number n ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.ZERO;
        return amount.setScale(2, RoundingMode.HALF_UP);
    }
}
