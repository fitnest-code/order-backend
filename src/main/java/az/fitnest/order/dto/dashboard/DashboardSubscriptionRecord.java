package az.fitnest.order.dto.dashboard;

import java.time.LocalDateTime;

/** One subscription as user-backend needs it for the dashboard lists. Dates are Baku local time. */
public record DashboardSubscriptionRecord(
        Long subscriptionId,
        Long userId,
        Long packageId,
        String packageName,
        /** Bought months, without campaign bonus months. */
        Integer durationMonths,
        String status,
        LocalDateTime startAt,
        LocalDateTime endAt,
        /** Chosen by the admin who assigned it, or null. */
        String paymentMethod,
        String paymentProvider,
        String paymentOrderId
) {}
