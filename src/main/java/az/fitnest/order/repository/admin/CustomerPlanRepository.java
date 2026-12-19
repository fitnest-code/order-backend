package az.fitnest.order.repository.admin;

import az.fitnest.order.model.entity.Subscription;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/** Read-only queries for the admin customers page. */
public interface CustomerPlanRepository extends Repository<Subscription, Long> {

    /** One row per customer, read straight from the columns. */
    interface CustomerPlanRow {
        Long getUserId();
        Long getPackageId();
        String getPackageName();
        Integer getDurationMonths();
        /** ACTIVE, FROZEN or FINISHED, by the same rules as the list filters. */
        String getState();
    }

    /**
     * Each customer's current subscription (active and not past its end, or frozen); if none, their latest
     * ended one. Subscriptions still being paid for (pending etc.) are not counted. One query per page,
     * served by idx_subscription_user_id.
     */
    @Query(nativeQuery = true, value = """
            SELECT DISTINCT ON (s.user_id)
                   s.user_id                                            AS userId,
                   s.plan_id                                            AS packageId,
                   p.name                                               AS packageName,
                   COALESCE(s.paid_duration_months, o.duration_months)  AS durationMonths,
                   CASE
                       WHEN s.status = 'FROZEN' THEN 'FROZEN'
                       WHEN s.status = 'ACTIVE' AND (s.end_at IS NULL OR s.end_at > :now) THEN 'ACTIVE'
                       ELSE 'FINISHED'
                   END                                                  AS state
            FROM subscriptions s
            JOIN subscription_packages p ON p.id = s.plan_id
            LEFT JOIN membership_plan_options o ON o.id = s.option_id
            WHERE s.user_id IN (:userIds)
              AND s.status IN ('ACTIVE', 'FROZEN', 'FINISHED', 'EXPIRED', 'CANCELLED')
            ORDER BY s.user_id,
                     CASE WHEN s.status = 'FROZEN'
                               OR (s.status = 'ACTIVE' AND (s.end_at IS NULL OR s.end_at > :now)) THEN 0 ELSE 1 END,
                     s.start_at DESC,
                     s.subscription_id DESC
            """)
    List<CustomerPlanRow> findCustomerPlans(@Param("userIds") Collection<Long> userIds, @Param("now") LocalDateTime now);
}
