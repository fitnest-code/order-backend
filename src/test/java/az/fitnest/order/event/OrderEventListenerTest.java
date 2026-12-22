package az.fitnest.order.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrderEventListenerTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OrderEventListener listener = new OrderEventListener(jdbc, new ObjectMapper());

    @Test
    void hardDeleteRemovesOnlyThatUsersRows() {
        listener.consumeUserEvent("{\"eventType\":\"USER_HARD_DELETED\",\"userId\":7}");

        for (String table : new String[]{"subscriptions", "subscription_freezes", "subscription_home_gym", "promo_grant", "gym_visits"}) {
            verify(jdbc).update("DELETE FROM " + table + " WHERE user_id = ?", 7L);
        }
    }

    @Test
    void aFailedDeleteIsThrownSoKafkaRetries() {
        when(jdbc.update(anyString(), eq(7L))).thenThrow(new DataAccessResourceFailureException("db down"));

        assertThrows(DataAccessResourceFailureException.class,
                () -> listener.consumeUserEvent("{\"eventType\":\"USER_HARD_DELETED\",\"userId\":7}"));
    }

    @Test
    void otherEventsAndBadMessagesDeleteNothing() {
        listener.consumeUserEvent("{\"eventType\":\"ACCOUNT_DEACTIVATED\",\"userId\":7}");
        listener.consumeUserEvent("{\"eventType\":\"USER_HARD_DELETED\"}");
        listener.consumeUserEvent("not json");

        verifyNoInteractions(jdbc);
    }
}
