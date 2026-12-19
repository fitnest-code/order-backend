package az.fitnest.order.service.dashboard;

import az.fitnest.order.util.SqlValues;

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
            byDay.put(SqlValues.date(row[0]), SqlValues.doubleValue(row[1]));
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
