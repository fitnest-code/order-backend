package az.fitnest.order.service.dashboard;

import az.fitnest.order.dto.dashboard.DashboardPackageCard;
import az.fitnest.order.dto.dashboard.DashboardPackageCard.DurationCount;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionSummaryResponse;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.model.entity.SubscriptionFreeze;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.enums.FreezeStatus;
import az.fitnest.order.repository.SubscriptionDailyCountRepository;
import az.fitnest.order.repository.SubscriptionDailyCountRepository.DailyCount;
import az.fitnest.order.repository.SubscriptionFreezeRepository;
import az.fitnest.order.repository.SubscriptionHomeGymRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardSubscriptionServiceTest {

    /** Five days, so the period before is 5-9 November. */
    private static final LocalDate FROM = LocalDate.of(2026, 11, 10);
    private static final LocalDate TO = LocalDate.of(2026, 11, 14);
    private static final long TEAM_MEMBER = 99;

    @Mock
    private SubscriptionRepository subscriptionRepository;
    @Mock
    private SubscriptionPackageRepository subscriptionPackageRepository;
    @Mock
    private SubscriptionHomeGymRepository subscriptionHomeGymRepository;
    @Mock
    private SubscriptionFreezeRepository subscriptionFreezeRepository;
    @Mock
    private SubscriptionDailyCountRepository dailyCountRepository;

    @InjectMocks
    private DashboardSubscriptionService service;

    @Test
    void comparesEachPeriodWithTheOneBeforeIt() {
        when(subscriptionRepository.countStartsByDay(LocalDate.of(2026, 11, 5).atStartOfDay(),
                LocalDateTime.of(2026, 11, 14, 23, 59, 59, 999_999_000), List.of(TEAM_MEMBER)))
                .thenReturn(List.<Object[]>of(day(9, 2), day(10, 1), day(14, 2)));
        when(subscriptionRepository.countEndsByDay(anyList(), any(), any(), any()))
                .thenReturn(List.<Object[]>of(day(5, 4), day(12, 3)));
        when(subscriptionRepository.countRenewalsByDay(any(), any(), any()))
                .thenReturn(List.<Object[]>of(day(14, 1)));
        when(subscriptionRepository.countStartedPerPackage(any(), any(), any()))
                .thenReturn(List.of(new Object[]{1L, 1L}, new Object[]{2L, 3L}));

        DashboardSubscriptionSummaryResponse res = service.getSummary(FROM, TO, Set.of(TEAM_MEMBER));

        assertEquals(List.of(1.0, 0.0, 0.0, 0.0, 2.0), res.sparkline());
        assertEquals(50.0, res.activeDeltaPct());
        assertTrue(res.activePositiveTrend());
        assertEquals(4L, res.last7DaysCount());
        assertEquals(3L, res.endedInPeriod());
        assertEquals(-1L, res.endedDelta());
        assertEquals(List.of(0.0, 0.0, 3.0, 0.0, 0.0), res.endedSparkline());
        assertEquals(1L, res.renewedInPeriod());
        assertEquals(1L, res.renewedDelta());
        assertNull(res.activeDelta());
        assertEquals(List.of(), res.activeSparkline());
    }

    @Test
    void buildsActiveHistoryAndPlanCards() {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Baku"));
        when(subscriptionRepository.findCurrentOrderByStartAt(any())).thenReturn(List.of(
                subscription(1, 4L, 3, now.minusDays(90), now.plusDays(10)),
                subscription(1, 1L, 1, now.minusDays(9), now.plusDays(21)),
                subscription(2, 1L, 12, now.minusDays(2), now.plusDays(360)),
                subscription(3, 4L, 3, now.minusDays(60), now.plusDays(31)),
                subscription(TEAM_MEMBER, 1L, 1, now.minusDays(1), now.plusDays(29))));
        when(subscriptionRepository.countByStatusPerPackage(eq("ACTIVE"), any()))
                .thenReturn(List.of(new Object[]{1L, 2L}, new Object[]{4L, 2L}));
        when(subscriptionRepository.countByStatusPerPackage("FROZEN", List.of(-1L)))
                .thenReturn(List.<Object[]>of(new Object[]{1L, 1L}));
        when(subscriptionRepository.countByStatusPerPackage("FROZEN", List.of(TEAM_MEMBER)))
                .thenReturn(List.<Object[]>of(new Object[]{1L, 1L}));
        when(subscriptionRepository.countStartedPerPackage(any(), any(), eq(List.of(TEAM_MEMBER))))
                .thenReturn(List.<Object[]>of(new Object[]{1L, 1L}));
        when(subscriptionPackageRepository.findAllOrdered()).thenReturn(List.of(
                plan(1L, "Bronze", true), plan(2L, "Silver", true), plan(4L, "Old", false), plan(5L, "Unused", false)));
        when(dailyCountRepository.findBetween(LocalDate.of(2026, 11, 9), TO)).thenReturn(List.of(
                new DailyCount(LocalDate.of(2026, 11, 9), 1L, "ACTIVE", 1),
                new DailyCount(LocalDate.of(2026, 11, 9), 1L, "FROZEN", 1),
                new DailyCount(LocalDate.of(2026, 11, 11), 1L, "ACTIVE", 3),
                new DailyCount(LocalDate.of(2026, 11, 14), 1L, "ACTIVE", 3),
                new DailyCount(LocalDate.of(2026, 11, 14), 4L, "ACTIVE", 2)));

        DashboardSubscriptionSummaryResponse res = service.getSummary(FROM, TO, Set.of(TEAM_MEMBER));

        // Customer 1 holds two and counts once, with the later one; the team member does not count.
        // Past days add up active and frozen.
        assertEquals(3L, res.activeCount());
        assertEquals(1L, res.frozenCount());
        assertEquals(2L, res.activeDelta());
        assertEquals(List.of(1.0, 2.0, 2.0, 2.0, 3.0), res.activeSparkline());
        assertEquals(List.of("Bronze", "Silver", "Old"),
                res.packageCards().stream().map(DashboardPackageCard::packageName).toList());
        DashboardPackageCard bronze = res.packageCards().get(0);
        assertEquals(2L, bronze.activeCount());
        assertEquals(66.7, bronze.sharePct());
        assertEquals(1L, bronze.activeDelta());
        assertEquals(1L, bronze.last7DaysCount());
        assertEquals(1L, bronze.endingIn30DaysCount());
        assertEquals(List.of(new DurationCount(1, 1), new DurationCount(3, 0), new DurationCount(6, 0),
                new DurationCount(12, 1)), bronze.durations());
        assertEquals(0L, res.packageCards().get(1).activeCount());
        assertEquals(4, res.packageCards().get(1).durations().size());
        assertEquals(res.activeCount(),
                res.packageCards().stream().mapToLong(DashboardPackageCard::activeCount).sum());
    }

    @Test
    void countsCustomersEndingWithinSevenDaysOfEachDay() {
        when(subscriptionRepository.findEndingBetween(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{1L, LocalDateTime.of(2026, 11, 1, 0, 0), LocalDateTime.of(2026, 11, 15, 12, 0)},
                // Same customer twice: counted once.
                new Object[]{1L, LocalDateTime.of(2026, 11, 2, 0, 0), LocalDateTime.of(2026, 11, 16, 0, 0)},
                // Starts on the 12th, so not counted before it.
                new Object[]{2L, LocalDateTime.of(2026, 11, 12, 10, 0), LocalDateTime.of(2026, 11, 18, 0, 0)},
                // Ends more than 7 days after every day in the range.
                new Object[]{3L, LocalDateTime.of(2026, 10, 1, 0, 0), LocalDateTime.of(2026, 11, 25, 0, 0)}));

        DashboardSubscriptionSummaryResponse res = service.getSummary(FROM, TO, Set.of());

        assertEquals(List.of(1.0, 1.0, 2.0, 2.0, 2.0), res.expiringSparkline());
    }

    @Test
    void countsFrozenSubscriptionsAtTheEndOfEachDay() {
        when(subscriptionRepository.countByStatusPerPackage(eq("FROZEN"), any()))
                .thenReturn(List.<Object[]>of(new Object[]{1L, 1L}));
        SubscriptionFreeze teamFreeze = freeze(FreezeStatus.ACTIVE, 1, 30, null);
        teamFreeze.setUserId(TEAM_MEMBER);
        when(subscriptionFreezeRepository.findOverlapping(any(), any(), any())).thenReturn(List.of(
                teamFreeze,
                // Running, past its planned end until the worker closes it: still frozen.
                freeze(FreezeStatus.ACTIVE, 12, 13, null),
                // Ended early on the 11th.
                freeze(FreezeStatus.ENDED_EARLY, 8, 14, 11),
                freeze(FreezeStatus.COMPLETED, 9, 10, null)));

        DashboardSubscriptionSummaryResponse res = service.getSummary(FROM, TO, Set.of(TEAM_MEMBER));

        assertEquals(List.of(1.0, 0.0, 1.0, 1.0, 1.0), res.frozenSparkline());
        assertEquals(-1L, res.frozenDelta());
    }

    private static Object[] day(int dayOfNovember, long count) {
        return new Object[]{LocalDate.of(2026, 11, dayOfNovember), count};
    }

    private static Subscription subscription(
            long userId, Long planId, int months, LocalDateTime start, LocalDateTime end) {
        Subscription subscription = new Subscription();
        subscription.setUserId(userId);
        subscription.setPackageId(planId);
        subscription.setPaidDurationMonths(months);
        subscription.setStartAt(start);
        subscription.setEndAt(end);
        return subscription;
    }

    private static SubscriptionPackage plan(Long id, String name, boolean active) {
        SubscriptionPackage plan = new SubscriptionPackage();
        plan.setId(id);
        plan.setName(name);
        plan.setIsActive(active);
        return plan;
    }

    private static SubscriptionFreeze freeze(FreezeStatus status, int start, int planEnd, Integer actualEnd) {
        return SubscriptionFreeze.builder()
                .userId(1L)
                .status(status)
                .startAt(LocalDateTime.of(2026, 11, start, 12, 0))
                .planEndAt(LocalDateTime.of(2026, 11, planEnd, 12, 0))
                .actualEndAt(actualEnd == null ? null : LocalDateTime.of(2026, 11, actualEnd, 12, 0))
                .build();
    }
}
