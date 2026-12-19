package az.fitnest.order.util;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * The one way to read values out of raw query rows (Object[] / Map from native SQL or JDBC).
 * Drivers differ: Hibernate gives Instant for timestamptz, JDBC gives java.sql types, counts may be
 * Long or BigInteger, sums BigDecimal. Never cast row values directly; use these.
 */
public final class SqlValues {

    private SqlValues() {
    }

    public static LocalDateTime dateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime t) return t;
        if (v instanceof Instant t) return LocalDateTime.ofInstant(t, ZoneId.systemDefault());
        if (v instanceof java.sql.Timestamp t) return t.toLocalDateTime();
        if (v instanceof OffsetDateTime t) return t.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        if (v instanceof LocalDate d) return d.atStartOfDay();
        throw new IllegalArgumentException("Not a date-time: " + v.getClass().getName());
    }

    public static LocalDate date(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate d) return d;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        if (v instanceof CharSequence s) return LocalDate.parse(s);
        return dateTime(v).toLocalDate();
    }

    public static Long longValue(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    public static double doubleValue(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    public static BigDecimal decimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal b) return b;
        if (v instanceof Number n) return new BigDecimal(n.toString());
        return new BigDecimal(v.toString());
    }
}
