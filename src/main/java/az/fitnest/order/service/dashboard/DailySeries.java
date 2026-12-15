package az.fitnest.order.service.dashboard;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Values per day from one grouped query, so a period, the one before it and its graph share it. */
record DailySeries(Map<LocalDate, Double> byDay) {

    static DailySeries of(List<Object[]> rows) {
        Map<LocalDate, Double> byDay = new HashMap<>();
        for (Object[] row : rows) {
            LocalDate day = row[0] instanceof java.sql.Date date ? date.toLocalDate() : (LocalDate) row[0];
            byDay.put(day, ((Number) row[1]).doubleValue());
        }
        return new DailySeries(byDay);
    }

    List<Double> between(LocalDate from, LocalDate to) {
        List<Double> series = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            series.add(byDay.getOrDefault(day, 0.0));
        }
        return series;
    }

    long count(LocalDate from, LocalDate to) {
        return Math.round(between(from, to).stream().mapToDouble(Double::doubleValue).sum());
    }
}
