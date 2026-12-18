package az.fitnest.order.grpc;

import az.fitnest.order.grpc.admin.GetCustomerPlansRequest;
import az.fitnest.order.grpc.admin.GetCustomerPlansResponse;
import az.fitnest.order.grpc.admin.PlanState;
import az.fitnest.order.repository.admin.CustomerPlanRepository;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminCustomerGrpcServiceTest {

    private static CustomerPlanRepository.CustomerPlanRow row(long user, long pkg, String name, Integer months, String state) {
        return new CustomerPlanRepository.CustomerPlanRow() {
            public Long getUserId() { return user; }
            public Long getPackageId() { return pkg; }
            public String getPackageName() { return name; }
            public Integer getDurationMonths() { return months; }
            public String getState() { return state; }
        };
    }

    @Test
    void mapsEachRowAndLeavesOutCustomersWithoutOne() {
        GetCustomerPlansResponse out = AdminCustomerGrpcService.toResponse(List.of(
                row(1, 2, "Silver", 3, "ACTIVE"), row(2, 3, "Gold", null, "FROZEN"), row(3, 1, null, 1, "FINISHED")));

        assertThat(out.getPlansMap()).containsOnlyKeys(1L, 2L, 3L);
        assertThat(out.getPlansOrThrow(1L).getState()).isEqualTo(PlanState.PLAN_STATE_ACTIVE);
        assertThat(out.getPlansOrThrow(1L).getDurationMonths()).isEqualTo(3);
        assertThat(out.getPlansOrThrow(2L).getState()).isEqualTo(PlanState.PLAN_STATE_FROZEN);
        assertThat(out.getPlansOrThrow(2L).getDurationMonths()).isZero();
        assertThat(out.getPlansOrThrow(3L).getState()).isEqualTo(PlanState.PLAN_STATE_FINISHED);
        assertThat(out.getPlansOrThrow(3L).getPackageName()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void refusesARunawayRequestWithoutTouchingTheDatabase() {
        CustomerPlanRepository repo = mock(CustomerPlanRepository.class);
        StreamObserver<GetCustomerPlansResponse> observer = mock(StreamObserver.class);
        var request = GetCustomerPlansRequest.newBuilder()
                .addAllUserIds(LongStream.rangeClosed(1, AdminCustomerGrpcService.MAX_USER_IDS + 1).boxed().toList()).build();

        new AdminCustomerGrpcService(repo).getCustomerPlans(request, observer);

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(observer).onError(error.capture());
        assertThat(((StatusRuntimeException) error.getValue()).getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        verifyNoInteractions(repo);
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptyPageSkipsTheQuery() {
        CustomerPlanRepository repo = mock(CustomerPlanRepository.class);
        StreamObserver<GetCustomerPlansResponse> observer = mock(StreamObserver.class);

        new AdminCustomerGrpcService(repo).getCustomerPlans(GetCustomerPlansRequest.getDefaultInstance(), observer);

        verify(observer).onNext(GetCustomerPlansResponse.getDefaultInstance());
        verify(repo, never()).findCustomerPlans(any(), any());
    }
}
