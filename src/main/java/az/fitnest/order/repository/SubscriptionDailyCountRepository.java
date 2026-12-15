package az.fitnest.order.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/** Daily ACTIVE/FROZEN counts per plan, the history behind the admin dashboard graphs. */
@Repository
@RequiredArgsConstructor
public class SubscriptionDailyCountRepository {

    private final JdbcTemplate jdbcTemplate;

    public record DailyCount(LocalDate day, Long planId, String status, long count) {}

    /** Replaces the given day with the current counts; the last run of a day is what stays. */
    @Transactional
    public void record(LocalDate day) {
        jdbcTemplate.update("DELETE FROM subscription_daily_counts WHERE day = ?", day);
        jdbcTemplate.update("""
                INSERT INTO subscription_daily_counts (day, plan_id, status, sub_count)
                SELECT CAST(? AS DATE), plan_id, status, COUNT(*)
                FROM subscriptions
                WHERE status IN ('ACTIVE', 'FROZEN')
                GROUP BY plan_id, status
                ON CONFLICT (day, plan_id, status) DO UPDATE SET sub_count = EXCLUDED.sub_count
                """, day);
    }

    public List<DailyCount> findBetween(LocalDate from, LocalDate to) {
        return jdbcTemplate.query("""
                        SELECT day, plan_id, status, sub_count FROM subscription_daily_counts
                        WHERE day BETWEEN ? AND ? ORDER BY day
                        """,
                (rs, i) -> new DailyCount(rs.getObject("day", LocalDate.class), rs.getLong("plan_id"),
                        rs.getString("status"), rs.getLong("sub_count")),
                from, to);
    }
}
