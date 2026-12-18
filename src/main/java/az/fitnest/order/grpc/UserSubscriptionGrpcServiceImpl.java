package az.fitnest.order.grpc;

import az.fitnest.order.dto.ActiveSubscriptionResponse;
import az.fitnest.order.service.impl.UserSubscriptionService;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.format.DateTimeFormatter;
import java.util.List;

@GrpcService
@RequiredArgsConstructor
public class UserSubscriptionGrpcServiceImpl extends az.fitnest.order.grpc.UserSubscriptionServiceGrpc.UserSubscriptionServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(UserSubscriptionGrpcServiceImpl.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private final UserSubscriptionService subscriptionService;
    private final az.fitnest.order.service.freeze.FreezeFinalizeService freezeFinalizeService;
    private final az.fitnest.order.service.homegym.HomeGymService homeGymService;
    private final az.fitnest.order.repository.SubscriptionRepository subscriptionRepository;
    private final az.fitnest.order.repository.SubscriptionFreezeRepository subscriptionFreezeRepository;

    @Override
    public void getActiveSubscription(GetActiveSubscriptionRequest request, StreamObserver<az.fitnest.order.grpc.ActiveSubscriptionResponse> responseObserver) {
        try {
            Long userId = request.getUserId();
            ActiveSubscriptionResponse dto = subscriptionService.getActiveSubscription(userId);

            az.fitnest.order.grpc.ActiveSubscriptionResponse grpcResponse = buildGrpcActiveSubscriptionResponse(dto);
            responseObserver.onNext(grpcResponse);
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to get active subscription: " + e.getMessage())
                    .withCause(e)
                    .asRuntimeException());
        }
    }

    @Override
    public void getActiveSubscriptions(az.fitnest.order.grpc.GetActiveSubscriptionsRequest request, StreamObserver<az.fitnest.order.grpc.GetActiveSubscriptionsResponse> responseObserver) {
        try {
            az.fitnest.order.grpc.GetActiveSubscriptionsResponse.Builder responseBuilder = az.fitnest.order.grpc.GetActiveSubscriptionsResponse.newBuilder();
            java.util.Set<Long> everSubscribed = request.getUserIdsCount() == 0 ? java.util.Set.of()
                    : subscriptionRepository.findUserIdsWithSubscriptions(request.getUserIdsList());
            for (Long userId : request.getUserIdsList()) {
                try {
                    ActiveSubscriptionResponse dto = subscriptionService.getActiveSubscription(userId);
                    az.fitnest.order.grpc.ActiveSubscriptionResponse grpc = buildGrpcActiveSubscriptionResponse(dto);
                    if (isEnded(dto, everSubscribed.contains(userId))) {
                        grpc = grpc.toBuilder().setSubscriptionStatus("FINISHED").build();
                    }
                    responseBuilder.putSubscriptions(userId, grpc);
                } catch (Exception e) {
                    log.error("Failed to get active subscription for user {}: {}", userId, e.getMessage());
                }
            }
            responseObserver.onNext(responseBuilder.build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to get active subscriptions: " + e.getMessage())
                    .withCause(e)
                    .asRuntimeException());
        }
    }

    /**
     * Admin list: a user stays "finished" until they renew — same rule as the FINISHED filter.
     * Covers a latest row that is EXPIRED/CANCELLED (reported as no plan) and an ACTIVE row past its end
     * that the hourly expiry job has not closed yet.
     */
    static boolean isEnded(ActiveSubscriptionResponse dto, boolean everSubscribed) {
        var sub = dto != null ? dto.subscription() : null;
        if (sub == null || sub.getSubscriptionId() == null) {
            return everSubscribed;
        }
        return "ACTIVE".equalsIgnoreCase(sub.getRawStatus())
                && sub.getEndAt() != null && sub.getEndAt().isBefore(java.time.LocalDate.now());
    }

    private az.fitnest.order.grpc.ActiveSubscriptionResponse buildGrpcActiveSubscriptionResponse(ActiveSubscriptionResponse dto) {
        az.fitnest.order.grpc.ActiveSubscriptionResponse.Builder grpcResponse = az.fitnest.order.grpc.ActiveSubscriptionResponse.newBuilder();

        String rawStatus = (dto != null && dto.subscription() != null && dto.subscription().getRawStatus() != null)
                ? dto.subscription().getRawStatus()
                : (dto != null ? dto.status() : "None");

        if (rawStatus != null) {
            grpcResponse.setSubscriptionStatus(rawStatus);
        }
        if (dto != null && dto.subscription() != null) {
            var sub = dto.subscription();
            if (sub.getPackageName() != null) grpcResponse.setPackageName(sub.getPackageName());
            if (sub.getPackageId() != null) grpcResponse.setPackageId(Long.parseLong(sub.getPackageId()));
            if (sub.getTotalLimit() != null) grpcResponse.setTotalLimit(sub.getTotalLimit());
            if (sub.getRemainingLimit() != null) grpcResponse.setRemainingLimit(sub.getRemainingLimit());
            if (sub.getEndAt() != null) grpcResponse.setExpiresAt(sub.getEndAt().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")));
            if (sub.getPaymentMethod() != null) grpcResponse.setPaymentMethod(sub.getPaymentMethod());
            if (sub.getPaymentProvider() != null) grpcResponse.setPaymentProvider(sub.getPaymentProvider());
            grpcResponse.setHomeGymMode(sub.isHomeGymMode());
            if (sub.getSubscriptionId() != null) grpcResponse.setSubscriptionId(sub.getSubscriptionId());
        }
        return grpcResponse.build();
    }

    @Override
    public void getUserIdsByPackageId(az.fitnest.order.grpc.GetUserIdsByPackageIdRequest request, StreamObserver<az.fitnest.order.grpc.GetUserIdsByPackageIdResponse> responseObserver) {
        try {
            Long packageId = request.getPackageId();
            List<Long> userIds = subscriptionService.getUserIdsByPackageId(packageId);
            az.fitnest.order.grpc.GetUserIdsByPackageIdResponse response = az.fitnest.order.grpc.GetUserIdsByPackageIdResponse.newBuilder()
                .addAllUserIds(userIds)
                .build();
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to get user IDs: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
        }
    }

    @Override
    public void getUserIdsByDurationMonths(az.fitnest.order.grpc.GetUserIdsByDurationMonthsRequest request, StreamObserver<az.fitnest.order.grpc.GetUserIdsByPackageIdResponse> responseObserver) {
        try {
            int durationMonths = request.getDurationMonths();
            List<Long> userIds = subscriptionService.getUserIdsByDurationMonths(durationMonths);
            az.fitnest.order.grpc.GetUserIdsByPackageIdResponse response = az.fitnest.order.grpc.GetUserIdsByPackageIdResponse.newBuilder()
                .addAllUserIds(userIds)
                .build();
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to get user IDs by duration: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
        }
    }

    @Override
    public void getUserIdsByType(az.fitnest.order.grpc.GetUserIdsByTypeRequest request, StreamObserver<az.fitnest.order.grpc.GetUserIdsByPackageIdResponse> responseObserver) {
        try {
            String type = request.getType();
            List<Long> userIds = subscriptionService.getUserIdsByType(type);
            az.fitnest.order.grpc.GetUserIdsByPackageIdResponse response = az.fitnest.order.grpc.GetUserIdsByPackageIdResponse.newBuilder()
                .addAllUserIds(userIds)
                .build();
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to get user IDs by type: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
        }
    }

    @Override
    public void assignSubscriptionToUser(az.fitnest.order.grpc.AssignSubscriptionToUserRequest request, StreamObserver<az.fitnest.order.grpc.AssignSubscriptionToUserResponse> responseObserver) {
        log.info("[gRPC] Received AssignSubscriptionToUser request: userId={}, planId={}, optionId={}", request.getUserId(), request.getPlanId(), request.getOptionId());
        try {
            var assignRequestBuilder = az.fitnest.order.dto.AdminAssignSubscriptionRequest.builder()
                .userId(request.getUserId())
                .planId(request.getPlanId())
                .optionId(request.getOptionId())
                .autoPaymentEnabled(request.getAutoPaymentEnabled())
                .applyCampaign(true);
            if (!request.getPurchasePaymentProvider().isBlank()) {
                assignRequestBuilder.purchasePaymentProvider(request.getPurchasePaymentProvider());
            }
            if (!request.getPurchasePaymentOrderId().isBlank()) {
                assignRequestBuilder.purchasePaymentOrderId(request.getPurchasePaymentOrderId());
            }
            if (request.getPurchaseBnplTerm() > 0) {
                assignRequestBuilder.purchaseBnplTerm(request.getPurchaseBnplTerm());
            }
            if (!request.getPaymentMethod().isBlank()) {
                assignRequestBuilder.paymentMethod(request.getPaymentMethod());
            }
            var assignRequest = assignRequestBuilder.build();
            var result = subscriptionService.assignSubscriptionToUser(assignRequest);
            az.fitnest.order.grpc.AssignSubscriptionToUserResponse response = az.fitnest.order.grpc.AssignSubscriptionToUserResponse.newBuilder()
                .setSubscriptionId(result.subscriptionId())
                .setUserId(result.userId())
                .setBonusMonths(result.bonusMonths() != null ? result.bonusMonths() : 0)
                .setCampaignApplied(Boolean.TRUE.equals(result.campaignApplied()))
                .setCampaignId(result.campaignId() != null ? result.campaignId() : 0L)
                .build();
            log.info("[gRPC] Successfully assigned subscription: subscriptionId={}, userId={}, planId={}, optionId={}", result.subscriptionId(), result.userId(), request.getPlanId(), request.getOptionId());
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to assign subscription: userId={}, planId={}, optionId={}", request.getUserId(), request.getPlanId(), request.getOptionId(), e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to assign subscription: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
        }
    }

    @Override
    public void getFilteredUserIds(az.fitnest.order.grpc.GetFilteredUserIdsRequest request, StreamObserver<az.fitnest.order.grpc.GetUserIdsByPackageIdResponse> responseObserver) {
        try {
            List<Long> userIds = subscriptionService.getFilteredUserIds(request);
            az.fitnest.order.grpc.GetUserIdsByPackageIdResponse response = az.fitnest.order.grpc.GetUserIdsByPackageIdResponse.newBuilder()
                    .addAllUserIds(userIds)
                    .build();
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to get filtered user IDs", e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to get filtered user IDs: " + e.getMessage())
                    .withCause(e)
                    .asRuntimeException());
        }
    }

    @Override
    public void getSubscriptionStatistics(az.fitnest.order.grpc.GetSubscriptionStatisticsRequest request, StreamObserver<az.fitnest.order.grpc.SubscriptionStatisticsResponse> responseObserver) {
        try {
            az.fitnest.order.grpc.SubscriptionStatisticsResponse response = subscriptionService.getSubscriptionStatistics();
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to get subscription statistics", e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to get statistics: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
        }
    }

    @Override
    public void freezeSession(az.fitnest.order.grpc.FreezeSessionRequest request, StreamObserver<az.fitnest.order.grpc.FreezeSessionResponse> responseObserver) {
        try {
            subscriptionService.freezeSession(request.getUserId());
            responseObserver.onNext(az.fitnest.order.grpc.FreezeSessionResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to freeze session for user {}", request.getUserId(), e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to freeze session: " + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void restoreSession(az.fitnest.order.grpc.RestoreSessionRequest request, StreamObserver<az.fitnest.order.grpc.RestoreSessionResponse> responseObserver) {
        try {
            subscriptionService.restoreSession(request.getUserId());
            responseObserver.onNext(az.fitnest.order.grpc.RestoreSessionResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to restore session for user {}", request.getUserId(), e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to restore session: " + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void consumeFrozenSession(az.fitnest.order.grpc.ConsumeFrozenSessionRequest request, StreamObserver<az.fitnest.order.grpc.ConsumeFrozenSessionResponse> responseObserver) {
        try {
            subscriptionService.consumeFrozenSession(request.getUserId());
            responseObserver.onNext(az.fitnest.order.grpc.ConsumeFrozenSessionResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to consume frozen session for user {}", request.getUserId(), e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to consume frozen session: " + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void getHomeGymContext(az.fitnest.order.grpc.GetHomeGymContextRequest request,
                                  StreamObserver<az.fitnest.order.grpc.GetHomeGymContextResponse> responseObserver) {
        try {
            az.fitnest.order.dto.homegym.HomeGymContext context =
                    homeGymService.getContext(request.getUserId(), request.getSubscriptionId());
            boolean found = context != null && context.subscriptionId() != null
                    && context.subscriptionStatus() != null;
            az.fitnest.order.grpc.GetHomeGymContextResponse.Builder response =
                    az.fitnest.order.grpc.GetHomeGymContextResponse.newBuilder()
                            .setFound(found);
            if (found) {
                response.setSubscriptionId(context.subscriptionId())
                        .setUserId(context.userId() != null ? context.userId() : 0L)
                        .setPackageId(context.packageId() != null ? context.packageId() : 0L)
                        .setSubscriptionStatus(context.subscriptionStatus())
                        .setEntryMode(context.entryMode() != null ? context.entryMode() : "")
                        .setHomeGymId(context.homeGymId() != null ? context.homeGymId() : 0L)
                        .setHomeVisitsThisPeriod(context.homeVisitsThisPeriod())
                        .setStandardVisitsThisPeriod(context.standardVisitsThisPeriod())
                        .setPeriodEndsAt(context.periodEndsAt() != null
                                ? context.periodEndsAt().toString() : "")
                        .setValidUntil(context.validUntil() != null ? context.validUntil().toString() : "")
                        .setActive(context.active());
            }
            responseObserver.onNext(response.build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to get home-gym context for subscription {}",
                    request.getSubscriptionId(), e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to get home-gym context: " + e.getMessage())
                    .withCause(e)
                    .asRuntimeException());
        }
    }

    @Override
    public void removeAllSubscriptionsOfUser(az.fitnest.order.grpc.RemoveAllSubscriptionsOfUserRequest request, StreamObserver<az.fitnest.order.grpc.RemoveAllSubscriptionsOfUserResponse> responseObserver) {
        try {
            subscriptionService.removeAllSubscriptionsOfUser(request.getUserId());
            responseObserver.onNext(az.fitnest.order.grpc.RemoveAllSubscriptionsOfUserResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to remove subscriptions: userId={}", request.getUserId(), e);
            responseObserver.onError(io.grpc.Status.INTERNAL.withDescription("Failed to remove subscriptions: " + e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void terminateActiveFreeze(az.fitnest.order.grpc.TerminateActiveFreezeRequest request, StreamObserver<az.fitnest.order.grpc.TerminateActiveFreezeResponse> responseObserver) {
        try {
            String reason = request.getReason() != null && !request.getReason().isBlank()
                    ? request.getReason()
                    : "SYSTEM";
            if (request.getSubscriptionId() > 0) {
                freezeFinalizeService.terminateActive(request.getSubscriptionId(), reason);
                if ("PAYMENT_REFUND_CANCEL".equalsIgnoreCase(reason)) {
                    subscriptionService.revokeCampaignBonusForRefund(request.getSubscriptionId(), null);
                    // Spec "Kənar hallar": refund ends the home gym and refreshes gym settlement.
                    homeGymService.onRefund(request.getSubscriptionId());
                }
            } else if (request.getUserId() > 0) {
                Long userId = request.getUserId();
                // Indexed (user_id, status) lookup — avoid loading full history
                subscriptionFreezeRepository.findByUserIdAndStatus(userId, az.fitnest.order.model.enums.FreezeStatus.ACTIVE)
                        .stream()
                        .map(az.fitnest.order.model.entity.SubscriptionFreeze::getSubscriptionId)
                        .distinct()
                        .forEach(subId -> freezeFinalizeService.terminateActive(subId, reason));
                subscriptionRepository.findByUserIdAndStatus(userId, "FROZEN")
                        .forEach(sub -> freezeFinalizeService.terminateActive(sub.getSubscriptionId(), reason));
                if ("PAYMENT_REFUND_CANCEL".equalsIgnoreCase(reason)) {
                    subscriptionService.revokeCampaignBonusForRefund(null, userId);
                    homeGymService.onRefundForUser(userId);
                }
            } else {
                responseObserver.onError(io.grpc.Status.INVALID_ARGUMENT
                        .withDescription("subscription_id or user_id required")
                        .asRuntimeException());
                return;
            }
            responseObserver.onNext(az.fitnest.order.grpc.TerminateActiveFreezeResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("[gRPC] Failed to terminate active freeze subscriptionId={} userId={}",
                    request.getSubscriptionId(), request.getUserId(), e);
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to terminate active freeze: " + e.getMessage())
                    .asRuntimeException());
        }
    }
}
