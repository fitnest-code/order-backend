package az.fitnest.order.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SqlValuesTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 19, 9, 12);

    @Test
    void everyDriverDateTypeReadsTheSame() {
        assertEquals(AT, SqlValues.dateTime(AT));
        assertEquals(AT, SqlValues.dateTime(java.sql.Timestamp.valueOf(AT)));
        ZonedDateTime local = AT.atZone(ZoneId.systemDefault());
        assertEquals(AT, SqlValues.dateTime(local.toInstant()));
        assertEquals(AT, SqlValues.dateTime(local.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC)));
        assertEquals(AT.toLocalDate(), SqlValues.date(java.sql.Date.valueOf(AT.toLocalDate())));
        assertEquals(AT.toLocalDate(), SqlValues.date("2026-12-19"));
        assertEquals(AT.toLocalDate(), SqlValues.date(AT));
        assertNull(SqlValues.dateTime(null));
        assertNull(SqlValues.date(null));
    }

    @Test
    void numbersOfAnyWidthRead() {
        assertEquals(7L, SqlValues.longValue(7));
        assertEquals(7L, SqlValues.longValue(BigInteger.valueOf(7)));
        assertNull(SqlValues.longValue(null));
        assertEquals(2.5, SqlValues.doubleValue(new BigDecimal("2.5")));
        assertEquals(0.0, SqlValues.doubleValue(null));
        assertEquals(new BigDecimal("3"), SqlValues.decimal(3L));
    }
}
