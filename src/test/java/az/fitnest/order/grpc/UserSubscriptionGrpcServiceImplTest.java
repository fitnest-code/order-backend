package az.fitnest.order.grpc;

import az.fitnest.order.dto.ActiveSubscriptionResponse;
import az.fitnest.order.dto.SubscriptionDetailsDto;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static az.fitnest.order.grpc.UserSubscriptionGrpcServiceImpl.isEnded;
import static org.assertj.core.api.Assertions.assertThat;

class UserSubscriptionGrpcServiceImplTest {

    private static ActiveSubscriptionResponse sub(String raw, LocalDate endAt) {
        return ActiveSubscriptionResponse.builder()
                .subscription(SubscriptionDetailsDto.builder().subscriptionId(1L).rawStatus(raw).endAt(endAt).build())
                .build();
    }

    private static ActiveSubscriptionResponse noPlan() {
        return ActiveSubscriptionResponse.builder().status("None")
                .subscription(SubscriptionDetailsDto.builder().build()).build();
    }

    @Test
    void finishedUntilRenewed() {
        assertThat(isEnded(noPlan(), true)).as("expired/cancelled latest").isTrue();
        assertThat(isEnded(noPlan(), false)).as("never subscribed").isFalse();
        assertThat(isEnded(sub("ACTIVE", LocalDate.now().minusDays(1)), true)).as("active past end").isTrue();
        assertThat(isEnded(sub("ACTIVE", LocalDate.now().plusDays(3)), true)).isFalse();
        assertThat(isEnded(sub("FROZEN", LocalDate.now().minusDays(1)), true)).isFalse();
    }
}
