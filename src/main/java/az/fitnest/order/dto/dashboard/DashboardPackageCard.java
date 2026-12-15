package az.fitnest.order.dto.dashboard;

import java.util.List;

public record DashboardPackageCard(
        Long packageId,
        String packageName,
        long activeCount,
        long frozenCount,
        long last7DaysCount,
        long endingIn30DaysCount,
        double sharePct,
        /** Against the day before the period; null until that day has been recorded. */
        Long activeDelta,
        List<DurationCount> durations
) {
    public record DurationCount(int months, long count) {}
}
