package az.fitnest.order.service.dashboard;

import az.fitnest.order.dto.dashboard.DashboardHomeGymCountItem;
import az.fitnest.order.dto.dashboard.DashboardPackageCard.DurationCount;
import az.fitnest.order.dto.dashboard.DashboardPackageCard;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionListItem;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionPage;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionStartItem;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionSummaryResponse;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.model.entity.SubscriptionFreeze;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.enums.FreezeStatus;
import az.fitnest.order.repository.SubscriptionDailyCountRepository;
import az.fitnest.order.repository.SubscriptionFreezeRepository;
import az.fitnest.order.repository.SubscriptionHomeGymRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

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

    @Transactional(readOnly = true)
    public DashboardSubscriptionSummaryResponse getSummary(LocalDate dateFrom, LocalDate dateTo) {
        LocalDate[] range = resolveRange(dateFrom, dateTo);
        LocalDate from = range[0];
        LocalDate to = range[1];
        LocalDate before = from.minusDays(1);
        LocalDate prevFrom = from.minusDays(ChronoUnit.DAYS.between(from, to) + 1);
        LocalDateTime start = prevFrom.atStartOfDay();
        LocalDateTime end = to.atTime(END_OF_DAY);
        LocalDateTime now = LocalDateTime.now(BAKU);

        DailySeries started = DailySeries.of(subscriptionRepository.countStartsByDay(start, end));
        DailySeries ended = DailySeries.of(subscriptionRepository.countEndsByDay(ENDED_STATUSES, start, end));
        DailySeries renewed = DailySeries.of(subscriptionRepository.countRenewalsByDay(start, end));
        long startedNow = started.count(from, to);
        long startedPrev = started.count(prevFrom, before);

        Map<Long, long[]> counts = countByPackage();
        long active = counts.values().stream().mapToLong(c -> c[0]).sum();
        long frozen = counts.values().stream().mapToLong(c -> c[1]).sum();
        ActiveHistory history = activeHistory(before, to);

        List<SubscriptionFreeze> freezes = subscriptionFreezeRepository.findOverlapping(
                before.atStartOfDay(), end, FreezeStatus.ACTIVE);
        List<Double> frozenSparkline = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            frozenSparkline.add((double) frozenAtEndOf(day, freezes));
        }

        return new DashboardSubscriptionSummaryResponse(
                active,
                frozen,
                ended.count(from, to),
                renewed.count(from, to),
                subscriptionRepository.countByStartAtBetween(now.minusDays(7), now),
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
                buildPackageCards(now, counts, active, history, before),
                from.toString(),
                to.toString()
        );
    }

    private static long frozenAtEndOf(LocalDate day, List<SubscriptionFreeze> freezes) {
        LocalDateTime moment = day.atTime(END_OF_DAY);
        return freezes.stream()
                .filter(f -> !f.getStartAt().isAfter(moment))
                .filter(f -> f.isActive()
                        || (f.getActualEndAt() != null ? f.getActualEndAt() : f.getPlanEndAt()).isAfter(moment))
                .count();
    }

    /** Recorded ACTIVE counts per day and plan. */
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

    private ActiveHistory activeHistory(LocalDate from, LocalDate to) {
        NavigableMap<LocalDate, Map<Long, Long>> byDay = new TreeMap<>();
        for (SubscriptionDailyCountRepository.DailyCount row : dailyCountRepository.findBetween(from, to)) {
            Map<Long, Long> plans = byDay.computeIfAbsent(row.day(), d -> new HashMap<>());
            if ("ACTIVE".equals(row.status())) {
                plans.put(row.planId(), row.count());
            }
        }
        return new ActiveHistory(byDay);
    }

    /** {active, frozen} per plan. */
    private Map<Long, long[]> countByPackage() {
        Map<Long, long[]> counts = new HashMap<>();
        for (Object[] row : subscriptionRepository.countGroupedByPackageAndStatus(List.of("ACTIVE", "FROZEN"))) {
            long[] pair = counts.computeIfAbsent((Long) row[0], id -> new long[2]);
            pair["ACTIVE".equals(row[1]) ? 0 : 1] = ((Number) row[2]).longValue();
        }
        return counts;
    }

    public List<DashboardHomeGymCountItem> homeGymCounts() {
        List<DashboardHomeGymCountItem> items = new ArrayList<>();
        for (Object[] row : subscriptionHomeGymRepository.countActiveHomeGymUsersByGym()) {
            Long gymId = (Long) row[0];
            long count = row[1] instanceof Number n ? n.longValue() : 0L;
            items.add(new DashboardHomeGymCountItem(gymId, count));
        }
        return items;
    }

    public DashboardSubscriptionPage list(String status, Long packageId, int page, int size) {
        String normalized = normalizeStatus(status);
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        PageRequest pageable = PageRequest.of(safePage, safeSize);

        Page<Subscription> result = packageId != null
                ? subscriptionRepository.findByStatusAndPackageId(normalized, packageId, pageable)
                : subscriptionRepository.findByStatus(normalized, pageable);

        Map<Long, String> names = resolvePackageNames(
                result.getContent().stream().map(Subscription::getPackageId).distinct().toList());

        List<DashboardSubscriptionListItem> content = result.getContent().stream()
                .map(s -> toListItem(s, names))
                .toList();

        return new DashboardSubscriptionPage(
                content,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    public String exportCsv(String status, Long packageId) {
        String normalized = normalizeStatus(status);
        List<Subscription> rows = packageId != null
                ? subscriptionRepository.findByStatusAndPackageId(normalized, packageId)
                : subscriptionRepository.findByStatus(normalized);

        Map<Long, String> names = resolvePackageNames(
                rows.stream().map(Subscription::getPackageId).distinct().toList());

        StringBuilder sb = new StringBuilder();
        sb.append("subscriptionId,userId,packageId,packageName,status,startAt,endAt,isUpgraded\n");
        for (Subscription s : rows) {
            sb.append(s.getSubscriptionId()).append(',')
                    .append(s.getUserId()).append(',')
                    .append(s.getPackageId()).append(',')
                    .append(csv(names.getOrDefault(s.getPackageId(), ""))).append(',')
                    .append(csv(s.getStatus())).append(',')
                    .append(s.getStartAt() != null ? s.getStartAt() : "").append(',')
                    .append(s.getEndAt() != null ? s.getEndAt() : "").append(',')
                    .append(Boolean.TRUE.equals(s.getIsUpgraded())).append('\n');
        }
        return sb.toString();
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
            LocalDateTime now, Map<Long, long[]> counts, long totalActive, ActiveHistory history, LocalDate before) {
        Map<Long, Long> started7 = toLongMap(subscriptionRepository.countStartedByPackageBetween(
                now.minusDays(7), now));
        Map<Long, Long> ending30 = toLongMap(subscriptionRepository.countEndingByPackageBetween(
                now, now.plusDays(30)));
        Map<Long, List<DurationCount>> durations = new HashMap<>();
        for (Object[] row : subscriptionRepository.countActiveByPackageAndDuration()) {
            if (row[1] instanceof Number months) {
                durations.computeIfAbsent((Long) row[0], id -> new ArrayList<>())
                        .add(new DurationCount(months.intValue(), ((Number) row[2]).longValue()));
            }
        }

        // Plans on sale are always shown; a retired one only while somebody still has it.
        return subscriptionPackageRepository.findAllOrdered().stream()
                .filter(pkg -> Boolean.TRUE.equals(pkg.getIsActive()) || counts.containsKey(pkg.getId()))
                .map(pkg -> {
                    Long id = pkg.getId();
                    long[] count = counts.getOrDefault(id, new long[2]);
                    double share = totalActive > 0 ? count[0] * 100.0 / totalActive : 0.0;
                    return new DashboardPackageCard(
                            id,
                            pkg.getName(),
                            count[0],
                            count[1],
                            started7.getOrDefault(id, 0L),
                            ending30.getOrDefault(id, 0L),
                            Math.round(share * 10.0) / 10.0,
                            history.deltaFrom(before, id, count[0]),
                            durations.getOrDefault(id, List.of()).stream()
                                    .sorted(Comparator.comparingInt(DurationCount::months)).toList());
                })
                .toList();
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

    private Map<Long, String> resolvePackageNames(List<Long> packageIds) {
        Map<Long, String> names = new HashMap<>();
        if (packageIds == null || packageIds.isEmpty()) {
            return names;
        }
        for (SubscriptionPackage pkg : subscriptionPackageRepository.findAllById(packageIds)) {
            names.put(pkg.getId(), pkg.getName());
        }
        return names;
    }

    private static DashboardSubscriptionListItem toListItem(Subscription s, Map<Long, String> names) {
        return new DashboardSubscriptionListItem(
                s.getSubscriptionId(),
                s.getUserId(),
                s.getPackageId(),
                names.getOrDefault(s.getPackageId(), "Package " + s.getPackageId()),
                s.getStatus(),
                s.getStartAt() != null ? s.getStartAt().toString() : null,
                s.getEndAt() != null ? s.getEndAt().toString() : null,
                s.getIsUpgraded()
        );
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String upper = status.trim().toUpperCase();
        if (!"ACTIVE".equals(upper) && !"FROZEN".equals(upper)) {
            throw new IllegalArgumentException("status must be ACTIVE or FROZEN");
        }
        return upper;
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

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
