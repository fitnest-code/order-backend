package az.fitnest.order.grpc;

import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.entity.PlanBenefit;
import az.fitnest.order.pricingcampaign.dto.PricingDto;
import az.fitnest.order.pricingcampaign.service.PricingCampaignService;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import net.devh.boot.grpc.server.service.GrpcService;

import java.math.BigDecimal;

@GrpcService
@RequiredArgsConstructor
public class SubscriptionPackageGrpcServiceImpl extends SubscriptionPackageServiceGrpc.SubscriptionPackageServiceImplBase {

    private final SubscriptionPackageRepository packageRepository;
    private final az.fitnest.order.service.impl.UserSubscriptionService userSubscriptionService;
    private final az.fitnest.order.service.homegym.HomeGymCheckInService homeGymCheckInService;
    private final PricingCampaignService pricingCampaignService;

    @Override
    public void getPackageNamesByIds(GetPackageNamesByIdsRequest request, StreamObserver<GetPackageNamesByIdsResponse> responseObserver) {
        try {
            var packages = packageRepository.findAllById(request.getPackageIdsList());
            GetPackageNamesByIdsResponse.Builder responseBuilder = GetPackageNamesByIdsResponse.newBuilder();
            for (SubscriptionPackage pkg : packages) {
                PackageNameInfo.Builder pkgBuilder = PackageNameInfo.newBuilder()
                        .setPackageId(pkg.getId())
                        .setName(pkg.getName() != null ? pkg.getName() : "");
                responseBuilder.addPackages(pkgBuilder.build());
            }
            responseObserver.onNext(responseBuilder.build());
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to fetch package names by IDs: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
            return;
        }
        responseObserver.onCompleted();
    }

    @Override
    public void checkIn(az.fitnest.order.grpc.CheckInRequest request, StreamObserver<az.fitnest.order.grpc.CheckInResponse> responseObserver) {
        try {
            az.fitnest.order.dto.homegym.HomeGymCheckInContext context =
                    new az.fitnest.order.dto.homegym.HomeGymCheckInContext(
                            request.getUserId(),
                            request.getGymId(),
                            request.getConsumeFrozen(),
                            emptyToNull(request.getConfirmation()),
                            emptyToNull(request.getConfirmationToken()),
                            request.getTimeSlotRuleId() > 0 ? request.getTimeSlotRuleId() : null,
                            emptyToNull(request.getPricePackage()),
                            java.math.BigDecimal.valueOf(request.getSinglePrice()),
                            java.math.BigDecimal.valueOf(request.getUnlimitedPrice()),
                            emptyToNull(request.getQrScanId()),
                            emptyToNull(request.getGymName()),
                            // proto3 optional: hasCategoryId distinguishes unset from 0; non-positive ids are treated as unknown.
                            request.hasCategoryId() && request.getCategoryId() > 0 ? request.getCategoryId() : null,
                            request.getSubcategory());
            az.fitnest.order.dto.homegym.HomeGymCheckInResult result = homeGymCheckInService.checkIn(context);

            az.fitnest.order.grpc.CheckInResponse.Builder response = az.fitnest.order.grpc.CheckInResponse.newBuilder()
                    .setSuccess(result.success())
                    .setMessage(result.messageKey() != null ? result.messageKey() : "")
                    .setDecision(result.decision() != null ? result.decision().name() : "")
                    .setMessageKey(result.messageKey() != null ? result.messageKey() : "")
                    .setEntryType(result.entryType() != null ? result.entryType().name() : "")
                    .setVisitId(result.visitId() != null ? result.visitId() : 0L)
                    .setHomeGymId(result.homeGymId() != null ? result.homeGymId() : 0L)
                    .setStandardVisitsUsed(result.standardVisitsUsed())
                    .setStandardVisitsLimit(result.standardVisitsLimit())
                    .setHomeVisitsThisPeriod(result.homeVisitsThisPeriod())
                    .setUnlocksAt(result.unlocksAt() != null ? result.unlocksAt().toString() : "")
                    .setRenewsAt(result.renewsAt() != null ? result.renewsAt().toString() : "")
                    .setConfirmationType(result.confirmationType() != null ? result.confirmationType() : "")
                    .setConfirmationToken(result.confirmationToken() != null ? result.confirmationToken() : "")
                    .setConfirmationExpiresAt(result.confirmationExpiresAt() != null
                            ? result.confirmationExpiresAt().toString() : "")
                    .setGymName(request.getGymName())
                    .setAvailableHours(request.getAvailableHours())
                    .setTargetGymId(result.targetGymId() != null ? result.targetGymId() : 0L)
                    .setHomeGymName(result.homeGymName() != null ? result.homeGymName() : "")
                    .setNextHomeEntryAt(result.nextHomeEntryAt() != null
                            ? result.nextHomeEntryAt().toString() : "");
            responseObserver.onNext(response.build());
        } catch (Exception e) {
            responseObserver.onNext(az.fitnest.order.grpc.CheckInResponse.newBuilder()
                    .setSuccess(false)
                    .setMessage(e.getMessage() != null ? e.getMessage() : "Check-in failed")
                    .build());
        }
        responseObserver.onCompleted();
    }

    @Override
    public void changeVisitCategory(az.fitnest.order.grpc.ChangeVisitCategoryRequest request,
                                    StreamObserver<az.fitnest.order.grpc.ChangeVisitCategoryResponse> responseObserver) {
        try {
            String error = homeGymCheckInService.changeCategory(request.getUserId(), request.getGymId(),
                    request.getVisitId(), request.getCategoryId(), request.getSubcategory(),
                    java.math.BigDecimal.valueOf(request.getSinglePrice()),
                    java.math.BigDecimal.valueOf(request.getUnlimitedPrice()));
            responseObserver.onNext(az.fitnest.order.grpc.ChangeVisitCategoryResponse.newBuilder()
                    .setError(error != null ? error : "").build());
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                    .withDescription("Failed to change visit category: " + e.getMessage())
                    .withCause(e)
                    .asRuntimeException());
            return;
        }
        responseObserver.onCompleted();
    }

    private String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    @Override
    public void getGymPlans(GetGymPlansRequest request, StreamObserver<GetGymPlansResponse> responseObserver) {
        try {
            var packages = packageRepository.findByIsActiveTrueWithOptions();
            GetGymPlansResponse.Builder responseBuilder = GetGymPlansResponse.newBuilder();
            for (SubscriptionPackage pkg : packages) {
                responseBuilder.addPackages(mapPackageToGrpc(pkg));
            }
            responseObserver.onNext(responseBuilder.build());
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to fetch gym plans: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
            return;
        }
        responseObserver.onCompleted();
    }

    @Override
    public void checkPlanExists(CheckPlanExistsRequest request, StreamObserver<CheckPlanExistsResponse> responseObserver) {
        var opt = packageRepository.findById(request.getPackageId());
        if (opt.isPresent()) {
            responseObserver.onNext(CheckPlanExistsResponse.newBuilder()
                    .setExists(true)
                    .setIsActive(opt.get().getIsActive() != null && opt.get().getIsActive())
                    .build());
        } else {
            responseObserver.onNext(CheckPlanExistsResponse.newBuilder()
                    .setExists(false)
                    .setIsActive(false)
                    .build());
        }
        responseObserver.onCompleted();
    }

    @Override
    public void getPlansByIds(GetPlansByIdsRequest request, StreamObserver<GetPlansByIdsResponse> responseObserver) {
        try {
            var packages = packageRepository.findAllByIdWithOptions(request.getPackageIdsList());
            for (SubscriptionPackage pkg : packages) {
                if (pkg.getBenefits() != null) {
                    pkg.getBenefits().size();
                }
            }
            GetPlansByIdsResponse.Builder responseBuilder = GetPlansByIdsResponse.newBuilder();
            for (SubscriptionPackage pkg : packages) {
                responseBuilder.addPackages(mapPackageToGrpc(pkg));
            }
            responseObserver.onNext(responseBuilder.build());
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to fetch plans by IDs: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
            return;
        }
        responseObserver.onCompleted();
    }

    @Override
    public void checkOptionInPackageExists(az.fitnest.order.grpc.CheckOptionInPackageExistsRequest request, StreamObserver<az.fitnest.order.grpc.CheckOptionInPackageExistsResponse> responseObserver) {
        boolean exists = false;
        try {
            var opt = packageRepository.findFullById(request.getPackageId());
            if (opt.isPresent()) {
                var pkg = opt.get();
                if (pkg.getOptions() != null) {
                    exists = pkg.getOptions().stream().anyMatch(option -> option.getId().equals(request.getOptionId()));
                }
            }
            az.fitnest.order.grpc.CheckOptionInPackageExistsResponse response = az.fitnest.order.grpc.CheckOptionInPackageExistsResponse.newBuilder()
                .setExists(exists)
                .build();
            responseObserver.onNext(response);
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to check option in package: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
            return;
        }
        responseObserver.onCompleted();
    }

    @Override
    public void getOptionDetails(GetOptionDetailsRequest request, StreamObserver<GetOptionDetailsResponse> responseObserver) {
        try {
            var opt = packageRepository.findFullById(request.getPackageId());
            if (opt.isPresent()) {
                var pkg = opt.get();
                if (pkg.getOptions() != null) {
                    var option = pkg.getOptions().stream()
                        .filter(o -> o.getId().equals(request.getOptionId()))
                        .findFirst();
                    if (option.isPresent()) {
                        var optEntity = option.get();
                        // Legacy payment (gym epoint/ABB/BOB init) re-quotes here — must match BF checkout,
                        // not raw price_discounted, or display (v1 campaign) and charge diverge.
                        Long userId = request.getUserId() == 0 ? null : request.getUserId();
                        String currency = pkg.getCurrency() != null ? pkg.getCurrency() : "AZN";
                        GetOptionDetailsResponse.Builder response = GetOptionDetailsResponse.newBuilder()
                            .setCurrency(currency)
                            .setDurationMonths(optEntity.getDurationMonths() != null ? optEntity.getDurationMonths() : 0);
                        setCharge(response, optEntity, userId, pkg.getId());
                        responseObserver.onNext(response.build());
                        responseObserver.onCompleted();
                        return;
                    }
                }
            }
            responseObserver.onError(io.grpc.Status.NOT_FOUND
                .withDescription("Option or package not found")
                .asRuntimeException());
        } catch (Exception e) {
            responseObserver.onError(io.grpc.Status.INTERNAL
                .withDescription("Failed to get option details: " + e.getMessage())
                .withCause(e)
                .asRuntimeException());
        }
    }

    /**
     * Same rule as {@code PricingCheckoutService}: campaign final from priceStandard when applicable;
     * otherwise legacy {@code priceDiscounted ?: priceStandard}.
     */
    private void setCharge(GetOptionDetailsResponse.Builder response, PackageOption option, Long userId, Long packageId) {
        BigDecimal standard = option.getPriceStandard();
        Integer months = option.getDurationMonths();
        if (standard != null && months != null && months > 0) {
            PricingDto pricing = pricingCampaignService.computePricing(standard, months, userId, packageId);
            if (pricing.campaignApplied() && pricing.finalPrice() != null) {
                response.setAmount(pricing.finalPrice().doubleValue());
                if (pricing.campaignId() != null) {
                    response.setCampaignId(pricing.campaignId().toString());
                }
                return;
            }
        }
        if (option.getPriceDiscounted() != null) {
            response.setAmount(option.getPriceDiscounted().doubleValue());
            return;
        }
        response.setAmount(standard != null ? standard.doubleValue() : 0.0);
    }

    private SubscriptionPackageInfo mapPackageToGrpc(SubscriptionPackage pkg) {
        SubscriptionPackageInfo.Builder pkgBuilder = SubscriptionPackageInfo.newBuilder()
                .setPackageId(pkg.getId())
                .setName(pkg.getName() != null ? pkg.getName() : "")
                .setCurrency(pkg.getCurrency() != null ? pkg.getCurrency() : "AZN")
                .setIsActive(pkg.getIsActive() != null && pkg.getIsActive());

        if (pkg.getBenefits() != null) {
            for (az.fitnest.order.model.entity.PlanBenefit benefit : pkg.getBenefits()) {
                if (benefit.getDescription() != null) {
                    pkgBuilder.addBenefits(benefit.getDescription());
                }
            }
        }

        if (pkg.getOptions() != null) {
            for (PackageOption opt : pkg.getOptions()) {
                SubscriptionPackageOption.Builder optBuilder = SubscriptionPackageOption.newBuilder()
                        .setDurationMonths(opt.getDurationMonths() != null ? opt.getDurationMonths() : 0)
                        .setPriceStandard(opt.getPriceStandard() != null ? opt.getPriceStandard().toPlainString() : "0")
                        .setPriceDiscounted(opt.getPriceDiscounted() != null ? opt.getPriceDiscounted().toPlainString() : "")
                        .setEntryLimit(opt.getEntryLimit() != null ? opt.getEntryLimit() : (pkg.getEntryLimit() != null ? pkg.getEntryLimit() : 0))
                        .setFreezeDays(0);

                pkgBuilder.addOptions(optBuilder.build());
            }
        }
        return pkgBuilder.build();
    }
}
