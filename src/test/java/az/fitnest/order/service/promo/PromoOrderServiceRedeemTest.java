package az.fitnest.order.service.promo;

import az.fitnest.order.model.entity.promo.PromoGrant;
import az.fitnest.order.model.entity.promo.PromoGrantStatus;
import az.fitnest.order.repository.promo.PromoCampaignRepository;
import az.fitnest.order.repository.promo.PromoGrantRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PromoOrderServiceRedeemTest {
    private final PromoGrantRepository grants = mock(PromoGrantRepository.class);
    private final PromoGrantService grantService = mock(PromoGrantService.class);
    private final PromoOrderService service =
            new PromoOrderService(grants, mock(PromoCampaignRepository.class), grantService);
    private final UUID campaign = UUID.randomUUID();
    private final BigDecimal ten = BigDecimal.TEN;

    private PromoGrant grant(PromoGrantStatus status, String redeemedOrder) {
        PromoGrant g = new PromoGrant();
        g.setId(UUID.randomUUID());
        g.setStatus(status);
        g.setRedeemedOrderId(redeemedOrder);
        return g;
    }

    @Test
    void reservedGrant_isRedeemed() {
        PromoGrant g = grant(PromoGrantStatus.RESERVED, null);
        when(grants.findByAnyOrderId("o1")).thenReturn(List.of(g));
        service.redeemPromo("o1", "p1", ten, BigDecimal.ONE, ten, campaign, 5L);
        verify(grantService).redeem(g.getId(), "o1", "p1", ten, BigDecimal.ONE, ten);
    }

    @Test
    void expiredReservation_fallsBackToCampaignAndUser() {
        PromoGrant g = grant(PromoGrantStatus.GRANTED, null);
        when(grants.findByAnyOrderId("o1")).thenReturn(List.of());
        when(grants.findByCampaignIdAndUserIdWithLock(campaign, 5L)).thenReturn(Optional.of(g));
        service.redeemPromo("o1", "p1", ten, BigDecimal.ONE, ten, campaign, 5L);
        verify(grantService).redeem(g.getId(), "o1", "p1", ten, BigDecimal.ONE, ten);
    }

    @Test
    void redeemedByAnotherOrder_isFlaggedNotRedeemed() {
        when(grants.findByAnyOrderId("o1")).thenReturn(List.of());
        when(grants.findByCampaignIdAndUserIdWithLock(campaign, 5L))
                .thenReturn(Optional.of(grant(PromoGrantStatus.REDEEMED, "other")));
        service.redeemPromo("o1", "p1", ten, BigDecimal.ONE, ten, campaign, 5L);
        verify(grantService, never()).redeem(any(), any(), any(), any(), any(), any());
    }

    @Test
    void redelivery_whenAlreadyRedeemedByThisOrder_doesNothing() {
        when(grants.findByAnyOrderId("o1")).thenReturn(List.of());
        when(grants.findByCampaignIdAndUserIdWithLock(campaign, 5L))
                .thenReturn(Optional.of(grant(PromoGrantStatus.REDEEMED, "o1")));
        service.redeemPromo("o1", "p1", ten, BigDecimal.ONE, ten, campaign, 5L);
        verify(grantService, never()).redeem(any(), any(), any(), any(), any(), any());
    }

    @Test
    void orderWithoutPromo_isNoop() {
        when(grants.findByAnyOrderId("o1")).thenReturn(List.of());
        service.redeemPromo("o1", "p1", ten, BigDecimal.ZERO, ten, null, 5L);
        verify(grants, never()).findByCampaignIdAndUserIdWithLock(any(), any());
    }
}
