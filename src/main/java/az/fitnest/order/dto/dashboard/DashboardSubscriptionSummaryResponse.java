package az.fitnest.order.dto.dashboard;

import java.util.List;

/**
 * Deltas compare with the equally long period before this one, or with the day before it for
 * counts that describe a moment (active, frozen). Every graph ends on {@code dateTo}.
 */
public record DashboardSubscriptionSummaryResponse(
        long activeCount,
        long frozenCount,
        long endedInPeriod,
        long renewedInPeriod,
        long last7DaysCount,
        /** Change in new subscriptions, despite the name; kept for the deployed admin panel. */
        Double activeDeltaPct,
        boolean activePositiveTrend,
        /** New subscriptions per day. */
        List<Double> sparkline,
        /** Null until the day before the period has been recorded. */
        Long activeDelta,
        /** Starts at the first recorded day, so it can be shorter than the period. */
        List<Double> activeSparkline,
        long frozenDelta,
        List<Double> frozenSparkline,
        long endedDelta,
        List<Double> endedSparkline,
        long renewedDelta,
        List<Double> renewedSparkline,
        List<DashboardPackageCard> packageCards,
        String dateFrom,
        String dateTo,
        /** Customers with a subscription ending within 7 days of each day. */
        List<Double> expiringSparkline
) {}
