package az.fitnest.order.grpc;

import az.fitnest.order.grpc.admin.AdminCustomerServiceGrpc;
import az.fitnest.order.grpc.admin.CustomerPlan;
import az.fitnest.order.grpc.admin.GetCustomerPlansRequest;
import az.fitnest.order.grpc.admin.GetCustomerPlansResponse;
import az.fitnest.order.grpc.admin.PlanState;
import az.fitnest.order.repository.admin.CustomerPlanRepository;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Admin customers page: what each customer on the page holds, in one query. */
@GrpcService
@RequiredArgsConstructor
@Slf4j
public class AdminCustomerGrpcService extends AdminCustomerServiceGrpc.AdminCustomerServiceImplBase {

    /** A page is at most 100 rows; this only guards against a runaway caller. */
    static final int MAX_USER_IDS = 500;

    private final CustomerPlanRepository customerPlanRepository;

    @Override
    @Transactional(readOnly = true)
    public void getCustomerPlans(GetCustomerPlansRequest request, StreamObserver<GetCustomerPlansResponse> response) {
        if (request.getUserIdsCount() > MAX_USER_IDS) {
            response.onError(Status.INVALID_ARGUMENT.withDescription("at most " + MAX_USER_IDS + " user ids").asRuntimeException());
            return;
        }
        try {
            response.onNext(toResponse(request.getUserIdsCount() == 0 ? java.util.List.of()
                    : customerPlanRepository.findCustomerPlans(request.getUserIdsList(), LocalDateTime.now())));
            response.onCompleted();
        } catch (Exception e) {
            log.error("Admin customer plans failed for {} users", request.getUserIdsCount(), e);
            response.onError(Status.INTERNAL.withDescription("customer plans unavailable").asRuntimeException());
        }
    }

    static GetCustomerPlansResponse toResponse(java.util.List<CustomerPlanRepository.CustomerPlanRow> rows) {
        GetCustomerPlansResponse.Builder out = GetCustomerPlansResponse.newBuilder();
        for (var row : rows) {
            CustomerPlan.Builder plan = CustomerPlan.newBuilder()
                    .setPackageId(row.getPackageId())
                    .setState(stateOf(row.getState()));
            if (row.getPackageName() != null) plan.setPackageName(row.getPackageName());
            if (row.getDurationMonths() != null) plan.setDurationMonths(row.getDurationMonths());
            out.putPlans(row.getUserId(), plan.build());
        }
        return out.build();
    }

    private static PlanState stateOf(String state) {
        return switch (state) {
            case "ACTIVE" -> PlanState.PLAN_STATE_ACTIVE;
            case "FROZEN" -> PlanState.PLAN_STATE_FROZEN;
            default -> PlanState.PLAN_STATE_FINISHED;
        };
    }
}
