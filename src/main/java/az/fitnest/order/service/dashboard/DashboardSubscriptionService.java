package az.fitnest.order.service.dashboard;

import az.fitnest.order.util.SqlValues;

import az.fitnest.order.dto.dashboard.DashboardCampaignName;
import az.fitnest.order.dto.dashboard.DashboardHomeGymCountItem;
import az.fitnest.order.dto.dashboard.DashboardPackageCard.DurationCount;
import az.fitnest.order.dto.dashboard.DashboardPackageCard;
import az.fitnest.order.dto.dashboard.DashboardPlanOption;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionRecord;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionStartItem;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionSummaryResponse;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.model.entity.SubscriptionFreeze;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.enums.FreezeStatus;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRepository;
import az.fitnest.order.repository.SubscriptionDailyCountRepository;
import az.fitnest.order.repository.SubscriptionFreezeRepository;
import az.fitnest.order.repository.SubscriptionHomeGymRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DashboardSubscriptionService {

    private static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    /** Microseconds, as PostgreSQL stores them; nanoseconds would round up to the next day. */
    private static final LocalTime END_OF_DAY = LocalTime.MAX.truncatedTo(ChronoUnit.MICROS);
    private static final List<String> ENDED_STATUSES = List.of("FINISHED", "CANCELLED", "EXPIRED");

    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionPackageRepository subscriptionPackageRepository;
    private final SubscriptionHomeGymRepository subscriptionHomeGymRepository;
    private final SubscriptionFreezeRepository subscriptionFreezeRepository;
    private final SubscriptionDailyCountRepository dailyCountRepository;
    private final PricingCampaignRepository pricingCampaignRepository;

    @Transactional(readOnly = true)
    public DashboardSubscriptionSummaryResponse getSummary(
            LocalDate dateFrom, LocalDate dateTo, Set<Long> excludedUserIds) {
        LocalDate[] range = resolveRange(dateFrom, dateTo);
        LocalDate from = range[0];
        LocalDate to = range[1];
        LocalDate before = from.minusDays(1);
        LocalDate prevFrom = from.minusDays(ChronoUnit.DAYS.between(from, to) + 1);
        LocalDateTime start = prevFrom.atStartOfDay();
        LocalDateTime end = to.atTime(END_OF_DAY);
        LocalDateTime now = LocalDateTime.now(BAKU);
        List<Long> excluded = orNobody(excludedUserIds);

        DailySeries started = DailySeries.of(subscriptionRepository.countStartsByDay(start, end, excluded));
        DailySeries ended = DailySeries.of(subscriptionRepository.countEndsByDay(ENDED_STATUSES, start, end, excluded));
        DailySeries renewed = DailySeries.of(subscriptionRepository.countRenewalsByDay(start, end, excluded));
        long startedNow = started.count(from, to);
        long startedPrev = started.count(prevFrom, before);

        List<Subscription> current = currentSubscriptions(now, excludedUserIds);
        Map<Long, Long> activeByPlan = countByPlan(current);
        Map<Long, Long> frozenByPlan = toLongMap(
                subscriptionRepository.countByStatusPerPackage("FROZEN", excluded));
        Map<Long, Long> startedLast7Days = toLongMap(
                subscriptionRepository.countStartedPerPackage(now.minusDays(7), now, excluded));
        long active = current.size();
        long frozen = frozenByPlan.values().stream().mapToLong(Long::longValue).sum();
        ActiveHistory history = activeHistory(before, to, activeByPlan);

        List<SubscriptionFreeze> freezes = subscriptionFreezeRepository.findOverlapping(
                before.atStartOfDay(), end, FreezeStatus.ACTIVE).stream()
                .filter(freeze -> !excludedUserIds.contains(freeze.getUserId()))
                .toList();
        List<Double> frozenSparkline = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            frozenSparkline.add((double) frozenAtEndOf(day, freezes));
        }

        List<Double> expiringSparkline = expiringSparkline(from, to, excluded);

        return new DashboardSubscriptionSummaryResponse(
                active,
                frozen,
                ended.count(from, to),
                renewed.count(from, to),
                startedLast7Days.values().stream().mapToLong(Long::longValue).sum(),
                startedPrev > 0 ? (startedNow - startedPrev) * 100.0 / startedPrev : null,
                startedNow >= startedPrev,
                started.between(from, to),
                history.deltaFrom(before, active),
                history.series(from, to),
                frozen - frozenAtEndOf(before, freezes),
                frozenSparkline,
                ended.count(from, to) - ended.count(prevFrom, before),
                ended.between(from, to),
                renewed.count(from, to) - renewed.count(prevFrom, before),
                renewed.between(from, to),
                buildPackageCards(now, current, activeByPlan, frozenByPlan, startedLast7Days, history, before),
                from.toString(),
                to.toString(),
                expiringSparkline
        );
    }

    /**
     * Customers whose subscription ran out within 7 days of each day's end ("Abunəlikdə son 7 gün"),
     * rebuilt from start/end dates. Cancelled rows are left out: their end date is the cancel date.
     */
    private List<Double> expiringSparkline(LocalDate from, LocalDate to, List<Long> excluded) {
        List<Object[]> rows = subscriptionRepository.findEndingBetween(
                from.atStartOfDay(), to.plusDays(8).atStartOfDay(), excluded);
        List<Double> series = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            LocalDateTime moment = day.atTime(END_OF_DAY);
            LocalDateTime limit = moment.plusDays(7);
            series.add((double) rows.stream()
                    .filter(r -> !SqlValues.dateTime(r[1]).isAfter(moment))
                    .filter(r -> SqlValues.dateTime(r[2]).isAfter(moment) && !SqlValues.dateTime(r[2]).isAfter(limit))
                    .map(r -> (Long) r[0])
                    .distinct()
                    .count());
        }
        return series;
    }

    private static long frozenAtEndOf(LocalDate day, List<SubscriptionFreeze> freezes) {
        LocalDateTime moment = day.atTime(END_OF_DAY);
        return freezes.stream()
                .filter(f -> !f.getStartAt().isAfter(moment))
                .filter(f -> f.isActive()
                        || (f.getActualEndAt() != null ? f.getActualEndAt() : f.getPlanEndAt()).isAfter(moment))
                .count();
    }

    /** Recorded ACTIVE and FROZEN counts per day and plan. */
    private record ActiveHistory(NavigableMap<LocalDate, Map<Long, Long>> byDay) {

        Long deltaFrom(LocalDate day, long current) {
            Map<Long, Long> recorded = byDay.get(day);
            return recorded == null ? null : current - total(recorded);
        }

        Long deltaFrom(LocalDate day, Long packageId, long current) {
            Map<Long, Long> recorded = byDay.get(day);
            return recorded == null ? null : current - recorded.getOrDefault(packageId, 0L);
        }

        /** A day that was not recorded repeats the one before it. */
        List<Double> series(LocalDate from, LocalDate to) {
            List<Double> series = new ArrayList<>();
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                Map.Entry<LocalDate, Map<Long, Long>> entry = byDay.floorEntry(day);
                if (entry != null) {
                    series.add((double) total(entry.getValue()));
                }
            }
            return series;
        }

        private static long total(Map<Long, Long> counts) {
            return counts.values().stream().mapToLong(Long::longValue).sum();
        }
    }

    /**
     * The recorded counts cover every account, so what is not counted today (the team's own subscriptions)
     * is taken off each past day as well.
     */
    private ActiveHistory activeHistory(LocalDate from, LocalDate to, Map<Long, Long> activeByPlan) {
        Map<Long, Long> everybody = new HashMap<>();
        for (String status : List.of("ACTIVE", "FROZEN")) {
            toLongMap(subscriptionRepository.countByStatusPerPackage(status, orNobody(Set.of())))
                    .forEach((plan, count) -> everybody.merge(plan, count, Long::sum));
        }
        NavigableMap<LocalDate, Map<Long, Long>> byDay = new TreeMap<>();
        for (SubscriptionDailyCountRepository.DailyCount row : dailyCountRepository.findBetween(from, to)) {
            byDay.computeIfAbsent(row.day(), d -> new HashMap<>()).merge(row.planId(), row.count(), Long::sum);
        }
        byDay.values().forEach(plans -> plans.replaceAll((plan, count) -> Math.max(0,
                count - everybody.getOrDefault(plan, 0L) + activeByPlan.getOrDefault(plan, 0L))));
        return new ActiveHistory(byDay);
    }

    /**
     * The one definition of "active": ACTIVE, started and not over, or FROZEN. A customer holding two counts
     * once, with the later one. The customers module lists frozen ones apart, so its active number is lower.
     * shortcut: kept in memory, move the grouping to SQL when there are tens of thousands of them.
     */
    private List<Subscription> currentSubscriptions(LocalDateTime now, Set<Long> excludedUserIds) {
        Map<Long, Subscription> byUser = new LinkedHashMap<>();
        for (Subscription subscription : subscriptionRepository.findCurrentOrderByStartAt(now)) {
            if (!excludedUserIds.contains(subscription.getUserId())) {
                byUser.put(subscription.getUserId(), subscription);
            }
        }
        return List.copyOf(byUser.values());
    }

    private static Map<Long, Long> countByPlan(List<Subscription> subscriptions) {
        return subscriptions.stream()
                .collect(Collectors.groupingBy(Subscription::getPackageId, Collectors.counting()));
    }

    /** For NOT IN, which must not get an empty list. */
    private static List<Long> orNobody(Set<Long> userIds) {
        return userIds.isEmpty() ? List.of(-1L) : List.copyOf(userIds);
    }

    /** What every customer has right now. */
    @Transactional(readOnly = true)
    public List<DashboardSubscriptionRecord> activeRecords(Set<Long> excludedUserIds) {
        return toRecords(currentSubscriptions(LocalDateTime.now(BAKU), excludedUserIds));
    }

    /** Everything these customers ever had. */
    @Transactional(readOnly = true)
    public List<DashboardSubscriptionRecord> recordsOf(List<Long> userIds) {
        return userIds.isEmpty() ? List.of() : toRecords(subscriptionRepository.findByUserIdIn(userIds));
    }

    private List<DashboardSubscriptionRecord> toRecords(List<Subscription> subscriptions) {
        Map<Long, String> plans = subscriptionPackageRepository.findAll().stream()
                .collect(Collectors.toMap(SubscriptionPackage::getId, SubscriptionPackage::getName));
        Map<Long, Integer> optionMonths = optionMonths();
        return subscriptions.stream()
                .map(s -> new DashboardSubscriptionRecord(
                        s.getSubscriptionId(), s.getUserId(), s.getPackageId(), plans.get(s.getPackageId()),
                        months(s, optionMonths), s.getStatus(), s.getStartAt(), s.getEndAt(),
                        s.getPaymentMethod(), s.getPurchasePaymentProvider(), s.getPurchasePaymentOrderId()))
                .toList();
    }

    /** Names and months behind the ids that a payment keeps. */
    @Transactional(readOnly = true)
    public List<DashboardPlanOption> planOptions() {
        return subscriptionPackageRepository.findAllOptions().stream()
                .map(option -> new DashboardPlanOption(option.getId(), option.getSubscriptionPackage().getId(),
                        option.getSubscriptionPackage().getName(), option.getDurationMonths()))
                .toList();
    }

    /** Every pricing campaign, ended ones too, so old payments still show theirs. */
    @Transactional(readOnly = true)
    public List<DashboardCampaignName> campaignNames() {
        return pricingCampaignRepository.findAll().stream()
                .map(campaign -> new DashboardCampaignName(campaign.getId().toString(), campaignName(campaign)))
                .toList();
    }

    /** The Azerbaijani name, else the English one, else its type ("BLACK_FRIDAY" -> "Black Friday"), else its code. */
    static String campaignName(PricingCampaign campaign) {
        for (String name : new String[] {campaign.getNameAz(), campaign.getNameEn()}) {
            if (name != null && !name.isBlank()) {
                return name.trim();
            }
        }
        String type = campaign.getType();
        if (type != null && !type.isBlank() && !PricingCampaign.TYPE_SEASONAL_SALE.equals(type)) {
            return Arrays.stream(type.trim().toLowerCase().split("_"))
                    .filter(word -> !word.isEmpty())
                    .map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1))
                    .collect(Collectors.joining(" "));
        }
        return campaign.getCode();
    }

    private Map<Long, Integer> optionMonths() {
        return subscriptionPackageRepository.findAllOptions().stream()
                .filter(option -> option.getDurationMonths() != null)
                .collect(Collectors.toMap(PackageOption::getId, PackageOption::getDurationMonths));
    }

    private static Integer months(Subscription subscription, Map<Long, Integer> optionMonths) {
        return subscription.getPaidDurationMonths() != null
                ? subscription.getPaidDurationMonths() : optionMonths.get(subscription.getOptionId());
    }

    public List<DashboardHomeGymCountItem> homeGymCounts(Set<Long> excludedUserIds) {
        List<DashboardHomeGymCountItem> items = new ArrayList<>();
        for (Object[] row : subscriptionHomeGymRepository.countActiveHomeGymUsersByGym(orNobody(excludedUserIds))) {
            Long gymId = (Long) row[0];
            long count = row[1] instanceof Number n ? n.longValue() : 0L;
            items.add(new DashboardHomeGymCountItem(gymId, count));
        }
        return items;
    }

    /**
     * Latest ACTIVE/FROZEN startAt per user — purchaseDate for dashboard customers list.
     */
    public List<DashboardSubscriptionStartItem> purchaseDates(List<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        List<Subscription> subs = subscriptionRepository.findByUserIdInAndStatusIn(
                userIds, List.of("ACTIVE", "FROZEN"));
        Map<Long, Subscription> latest = new LinkedHashMap<>();
        for (Subscription s : subs) {
            Subscription existing = latest.get(s.getUserId());
            if (existing == null
                    || (s.getStartAt() != null && existing.getStartAt() != null
                    && s.getStartAt().isAfter(existing.getStartAt()))) {
                latest.put(s.getUserId(), s);
            }
        }
        return latest.values().stream()
                .map(s -> new DashboardSubscriptionStartItem(
                        s.getUserId(),
                        s.getStartAt() != null ? s.getStartAt().toString() : null,
                        s.getStatus(),
                        s.getPackageId()))
                .toList();
    }

    private List<DashboardPackageCard> buildPackageCards(
            LocalDateTime now, List<Subscription> current, Map<Long, Long> activeByPlan,
            Map<Long, Long> frozenByPlan, Map<Long, Long> startedLast7Days, ActiveHistory history, LocalDate before) {
        Map<Long, Integer> optionMonths = optionMonths();
        LocalDateTime in30Days = now.plusDays(30);

        // Plans on sale are always shown; a retired one only while somebody still has it.
        return subscriptionPackageRepository.findAllOrdered().stream()
                .filter(pkg -> Boolean.TRUE.equals(pkg.getIsActive())
                        || activeByPlan.containsKey(pkg.getId()) || frozenByPlan.containsKey(pkg.getId()))
                .map(pkg -> {
                    Long id = pkg.getId();
                    List<Subscription> own = current.stream().filter(s -> id.equals(s.getPackageId())).toList();
                    double share = current.isEmpty() ? 0 : own.size() * 100.0 / current.size();
                    return new DashboardPackageCard(
                            id,
                            pkg.getName(),
                            own.size(),
                            frozenByPlan.getOrDefault(id, 0L),
                            startedLast7Days.getOrDefault(id, 0L),
                            own.stream().filter(s -> s.getEndAt() != null && !s.getEndAt().isAfter(in30Days)).count(),
                            Math.round(share * 10.0) / 10.0,
                            history.deltaFrom(before, id, own.size()),
                            durations(own, optionMonths));
                })
                .toList();
    }

    /** The four lengths on sale are always there, also with nobody on them. */
    private static List<DurationCount> durations(List<Subscription> subscriptions, Map<Long, Integer> optionMonths) {
        Map<Integer, Long> counts = new TreeMap<>(Map.of(1, 0L, 3, 0L, 6, 0L, 12, 0L));
        for (Subscription subscription : subscriptions) {
            Integer months = months(subscription, optionMonths);
            if (months != null) {
                counts.merge(months, 1L, Long::sum);
            }
        }
        return counts.entrySet().stream().map(e -> new DurationCount(e.getKey(), e.getValue())).toList();
    }

    private static Map<Long, Long> toLongMap(List<Object[]> rows) {
        Map<Long, Long> map = new HashMap<>();
        for (Object[] row : rows) {
            Long id = (Long) row[0];
            long count = row[1] instanceof Number n ? n.longValue() : 0L;
            map.put(id, count);
        }
        return map;
    }

    private static LocalDate[] resolveRange(LocalDate dateFrom, LocalDate dateTo) {
        LocalDate today = LocalDate.now(BAKU);
        LocalDate to = dateTo != null ? dateTo : today;
        LocalDate from = dateFrom != null ? dateFrom : to.minusDays(29);
        if (from.isAfter(to)) {
            return new LocalDate[]{to, from};
        }
        return new LocalDate[]{from, to};
    }
}
