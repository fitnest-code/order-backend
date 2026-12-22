package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.exception.BadRequestException;
import az.fitnest.order.pricingcampaign.dto.CampaignReportV2Response;
import az.fitnest.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PricingCampaignReportServiceTest {

    @Mock OrderRepository orderRepository;
    @InjectMocks PricingCampaignReportService service;

    @Test
    void reportReturnsPurchaseCountAndDiscountTotal() {
        when(orderRepository.campaignTotals(eq("yeni_il_2027"),
                eq(LocalDateTime.of(2027, 1, 1, 0, 0)), eq(LocalDateTime.of(2027, 2, 1, 0, 0))))
                .thenReturn(new Object[] {3L, new BigDecimal("450.00"), new BigDecimal("1350.00")});

        CampaignReportV2Response r = service.report(" yeni_il_2027 ",
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31));

        assertEquals("yeni_il_2027", r.campaignCode());
        assertEquals(3L, r.purchaseCount());
        assertEquals(new BigDecimal("450.00"), r.totalDiscountAmount());
        assertEquals(new BigDecimal("1350.00"), r.totalPaidAmount());
        assertEquals(LocalDate.of(2027, 1, 1), r.dateFrom());
        assertEquals(LocalDate.of(2027, 1, 31), r.dateTo());
    }

    @Test
    void noDateBoundsQueriesWholeCampaign() {
        when(orderRepository.campaignTotals(eq("yeni_il_2027"), isNull(), isNull()))
                .thenReturn(new Object[] {0L, BigDecimal.ZERO, BigDecimal.ZERO});

        CampaignReportV2Response r = service.report("yeni_il_2027", null, null);

        assertEquals(0L, r.purchaseCount());
        assertEquals(BigDecimal.ZERO.setScale(2), r.totalDiscountAmount());
        assertNull(r.dateFrom());
        assertNull(r.dateTo());
        verify(orderRepository).campaignTotals("yeni_il_2027", null, null);
    }

    @Test
    void reversedDateRangeIsNormalized() {
        when(orderRepository.campaignTotals(eq("yeni_il_2027"),
                eq(LocalDateTime.of(2027, 1, 1, 0, 0)), eq(LocalDateTime.of(2027, 2, 1, 0, 0))))
                .thenReturn(new Object[] {1L, 100, 200});

        CampaignReportV2Response r = service.report("yeni_il_2027",
                LocalDate.of(2027, 1, 31), LocalDate.of(2027, 1, 1));

        assertEquals(LocalDate.of(2027, 1, 1), r.dateFrom());
        assertEquals(LocalDate.of(2027, 1, 31), r.dateTo());
        assertEquals(new BigDecimal("100.00"), r.totalDiscountAmount());
    }

    @Test
    void blankOrTooLongCodeIsRejected() {
        assertThrows(BadRequestException.class, () -> service.report(null, null, null));
        assertThrows(BadRequestException.class, () -> service.report("   ", null, null));
        assertThrows(BadRequestException.class, () -> service.report("x".repeat(65), null, null));
    }
}
