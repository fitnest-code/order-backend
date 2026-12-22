package az.fitnest.order.event;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderEventListener {

    /** Every table with a customer's rows. gym_settlement_line stays: it is what we owe the gym and names no customer. */
    private static final List<String> USER_TABLES = List.of(
            "user_campaign_redemptions", "campaign_impressions", "pricing_campaign_redemptions", "promo_grant",
            "freeze_audit_events", "freeze_idempotency_records", "freeze_outbox_events", "freeze_previews",
            "subscription_freezes", "subscription_freeze_entitlements",
            "home_gym_confirmation_token", "home_gym_idempotency", "subscription_home_gym", "primary_gym_selections_v4",
            "gym_visit_pricing_v4", "visit_attempt", "gym_visits", "orders", "subscriptions");

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "user-events", groupId = "order-user-events-group")
    @Transactional
    public void consumeUserEvent(String message) {
        Map<String, Object> event;
        try {
            event = objectMapper.readValue(message, new TypeReference<>() {});
        } catch (Exception e) {
            log.error("Failed to parse user event: {}", message, e);
            return;
        }
        Long userId = parseUserId(event.get("userId"));
        if ("USER_HARD_DELETED".equals(event.get("eventType")) && userId != null) {
            log.warn("Received USER_HARD_DELETED event for userId: {}. Deleting all order data.", userId);
            // A failure is thrown on purpose: Kafka retries, and nothing stays half deleted.
            USER_TABLES.forEach(table -> jdbcTemplate.update("DELETE FROM " + table + " WHERE user_id = ?", userId));
        }
    }

    private Long parseUserId(Object obj) {
        if (obj instanceof Number) {
            return ((Number) obj).longValue();
        } else if (obj instanceof String) {
            try {
                return Long.parseLong((String) obj);
            } catch (NumberFormatException e) {
                log.error("Failed to parse userId from string: {}", obj);
            }
        }
        return null;
    }
}
