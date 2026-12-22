package az.fitnest.order.repository;

import az.fitnest.order.model.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface OrderRepository extends JpaRepository<Order, String> {
    java.util.List<Order> findByType(String type);

    /**
     * Successful purchases of a campaign code in a Baku wall-clock window:
     * [purchaseCount, totalDiscountAmount, totalPaidAmount].
     * An order counts only once a subscription was actually assigned to it.
     */
    @Query("""
            SELECT COUNT(o), COALESCE(SUM(o.pricingDiscountAmount), 0), COALESCE(SUM(o.amount), 0)
            FROM Order o
            WHERE o.pricingCampaignCode = :code
              AND EXISTS (SELECT 1 FROM Subscription s WHERE s.purchasePaymentOrderId = o.orderId)
              AND (:from IS NULL OR o.createdAt >= :from)
              AND (:to IS NULL OR o.createdAt < :to)
            """)
    Object[] campaignTotals(@Param("code") String code,
                            @Param("from") LocalDateTime from,
                            @Param("to") LocalDateTime to);
}
