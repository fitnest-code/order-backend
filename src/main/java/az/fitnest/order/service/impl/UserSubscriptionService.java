package az.fitnest.order.service.impl;

import az.fitnest.order.util.PriceResolver;
import az.fitnest.order.dto.ActiveSubscriptionResponse;
import az.fitnest.order.dto.SubscriptionDetailsDto;
import az.fitnest.order.model.entity.CampaignOffer;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.repository.CampaignOfferRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import az.fitnest.order.util.UserContext;
import az.fitnest.order.event.SubscriptionEventPublisher;
import az.fitnest.order.service.TranslationService;
import az.fitnest.order.grpc.PaymentGrpcClient;
import az.fitnest.order.grpc.NotificationGrpcClient;
import java.util.Optional;
import java.util.Collections;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserSubscriptionService {

    /** Methods shown to admins (read side). */
    private static final java.util.Set<String> ADMIN_PAYMENT_METHODS = java.util.Set.of(
            "BIRBANK_BOL_ODE", "ABB_BNPL");
    /** Methods an admin may pick manually: ABB_BNPL is set automatically from the payment provider (SCRUM-314). */
    private static final java.util.Set<String> MANUAL_PAYMENT_METHODS = java.util.Set.of("BIRBANK_BOL_ODE");

    private final SubscriptionRepository subscriptionRepository;
    private final az.fitnest.order.config.HomeGymLimits homeGymLimits;
    private final SubscriptionPackageRepository packageRepository;
    private final az.fitnest.order.repository.GymVisitRepository gymVisitRepository;
    private final az.fitnest.order.repository.OrderRepository orderRepository;
    private final SubscriptionEventPublisher subscriptionEventPublisher;
    private final TranslationService translationService;
    private final PaymentGrpcClient paymentGrpcClient;
    private final NotificationGrpcClient notificationGrpcClient;
    private final jakarta.persistence.EntityManager entityManager;
    private final az.fitnest.order.service.freeze.FreezeEntitlementService freezeEntitlementService;
    private final az.fitnest.order.service.freeze.FreezeTierPolicyProvider freezeTierPolicyProvider;
    private final az.fitnest.order.service.freeze.SubscriptionFreezeService subscriptionFreezeService;
    private final az.fitnest.order.repository.SubscriptionFreezeRepository subscriptionFreezeRepository;
    private final az.fitnest.order.service.freeze.FreezeFinalizeService freezeFinalizeService;
    private final az.fitnest.order.service.CampaignEligibilityService campaignEligibilityService;
    private final az.fitnest.order.repository.UserCampaignRedemptionRepository userCampaignRedemptionRepository;
    private final az.fitnest.order.repository.CampaignOfferRepository campaignOfferRepository;
    private final az.fitnest.order.repository.CampaignRepository campaignRepository;

    @Transactional
    public boolean checkIn(Long userId, Long gymId, boolean consumeFrozen) {
        List<Subscription> activeSubs = subscriptionRepository.findByUserIdAndStatusIn(userId,
                List.of("ACTIVE", "FINISHED"));
        if (activeSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription subscription = activeSubs.stream()
                .max((a, b) -> {
                    if (a.getEndAt() != null && b.getEndAt() != null) {
                        return a.getEndAt().compareTo(b.getEndAt());
                    } else if (a.getEndAt() != null) {
                        return 1;
                    } else if (b.getEndAt() != null) {
                        return -1;
                    } else if (a.getStartAt() != null && b.getStartAt() != null) {
                        return a.getStartAt().compareTo(b.getStartAt());
                    } else {
                        return 0;
                    }
                })
                .get();

        if (subscription.getEndAt() != null && subscription.getEndAt().isBefore(LocalDateTime.now())) {
            throw new az.fitnest.order.exception.BadRequestException("error.membership_expired");
        }

        if (consumeFrozen) {
            if (subscription.getFrozenSessions() == null || subscription.getFrozenSessions() <= 0) {
                throw new az.fitnest.order.exception.BadRequestException("error.no_frozen_sessions_available");
            }
            subscription.setFrozenSessions(subscription.getFrozenSessions() - 1);
            subscriptionRepository.save(subscription);
            subscriptionEventPublisher.publishSubscriptionEvent(userId, "CHECKIN_FROZEN",
                    subscription.getSubscriptionId());
        } else {
            if ("FINISHED".equals(subscription.getStatus())) {
                throw new az.fitnest.order.exception.BadRequestException("error.no_remaining_visits");
            }
            if (subscription.getRemainingLimit() != null) {
                if (subscription.getRemainingLimit() <= 0) {
                    subscription.setStatus("FINISHED");
                    subscriptionRepository.save(subscription);
                    subscriptionEventPublisher.publishSubscriptionEvent(userId, "FINISHED",
                            subscription.getSubscriptionId());
                    throw new az.fitnest.order.exception.BadRequestException("error.no_remaining_visits");
                }
                subscription.setRemainingLimit(subscription.getRemainingLimit() - 1);
                boolean finishedNow = false;
                if (subscription.getRemainingLimit() == 0
                        && (subscription.getFrozenSessions() == null || subscription.getFrozenSessions() == 0)) {
                    subscription.setStatus("FINISHED");
                    finishedNow = true;
                }
                subscriptionRepository.save(subscription);
                // FINISHED invalidates admin stats; plain CHECKIN only clears the list cache.
                subscriptionEventPublisher.publishSubscriptionEvent(userId,
                        finishedNow ? "FINISHED" : "CHECKIN",
                        subscription.getSubscriptionId());
            }
        }

        az.fitnest.order.model.entity.GymVisit visit = az.fitnest.order.model.entity.GymVisit.builder()
                .userId(userId)
                .gymId(gymId)
                .subscriptionId(subscription.getSubscriptionId())
                .checkedInAt(LocalDateTime.now())
                .build();
        gymVisitRepository.save(visit);

        return true;
    }

    @Transactional(readOnly = true)
    public ActiveSubscriptionResponse getActiveSubscription(Long userId) {
        org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(UserSubscriptionService.class);
        try {
            String lang = UserContext.getCurrentLanguage();
            log.info("Fetching latest subscription for userId={}, lang={}", userId, lang);
            Subscription subscription = null;
            String subscriptionStatus = null;
            List<Subscription> allSubs = subscriptionRepository.findAllByUserIdOrderByStartAtDesc(userId);
            if (!allSubs.isEmpty()) {
                Subscription latest = allSubs.get(0);
                if (!"CANCELLED".equals(latest.getStatus()) && !"EXPIRED".equals(latest.getStatus())) {
                    subscription = latest;
                    checkLazyFinalize(subscription);
                    String rawStatus = subscription.getStatus();
                    if ("ACTIVE".equalsIgnoreCase(rawStatus) && subscription.getEndAt() != null &&
                            !subscription.getEndAt().isBefore(LocalDateTime.now()) &&
                            !subscription.getEndAt().isAfter(LocalDateTime.now().plusDays(7))) {
                        subscriptionStatus = "last_7_days";
                    } else {
                        subscriptionStatus = translationService.getTranslatedValue("SUBSCRIPTION_STATUS", rawStatus,
                                "name", lang);
                        if (subscriptionStatus == null || subscriptionStatus.isEmpty()) {
                            subscriptionStatus = rawStatus != null ? rawStatus.toLowerCase() : "unknown";
                            if (subscriptionStatus.length() > 0) {
                                subscriptionStatus = subscriptionStatus.substring(0, 1).toUpperCase()
                                        + subscriptionStatus.substring(1);
                            }
                        }
                    }
                    log.info("Found latest subscription for userId={}, subscriptionId={}, status={}", userId,
                            subscription.getSubscriptionId(), subscriptionStatus);
                }
            }
            if (subscription == null) {
                log.info("No subscription found for userId={}, returning No Plan", userId);
                String noPlanLabel = translationService.getTranslatedValue("SUBSCRIPTION_STATUS", "NONE", "name", lang);
                SubscriptionDetailsDto noPlanDetails = SubscriptionDetailsDto.builder()
                        .packageName(noPlanLabel != null ? noPlanLabel : "No Plan")
                        .frozenDaysUsed(0)
                        .allowedFreezeDays(0)
                        .remainingFreezeDays(0)
                        .automaticPaymentEnabled(false)
                        .build();
                return ActiveSubscriptionResponse.builder()
                        .status("None")
                        .subscription(noPlanDetails)
                        .build();
            }
            SubscriptionPackage pkg = packageRepository.findFullById(subscription.getPackageId())
                    .orElse(null);
            if (pkg == null) {
                log.warn("Package not found for packageId={} (userId={}), returning fallback details with status={}",
                        subscription.getPackageId(), userId, subscriptionStatus);
                SubscriptionDetailsDto fallbackDetails = SubscriptionDetailsDto.builder()
                        .subscriptionId(subscription.getSubscriptionId())
                        .packageId(String.valueOf(subscription.getPackageId()))
                        .packageName("Bilinməyən Paket")
                        .durationMonths(1)
                        .durationLabel("1 ay")
                        .effectivePrice(java.math.BigDecimal.ZERO)
                        .currency("AZN")
                        .totalLimit(subscription.getTotalLimit())
                        .remainingLimit(subscription.getRemainingLimit())
                        .startAt(subscription.getStartAt() != null ? subscription.getStartAt().toLocalDate() : null)
                        .endAt(subscription.getEndAt() != null ? subscription.getEndAt().toLocalDate() : null)
                        .frozenDaysUsed(0)
                        .allowedFreezeDays(0)
                        .remainingFreezeDays(0)
                        .automaticPaymentEnabled(false)
                        .build();
                return ActiveSubscriptionResponse.builder()
                        .status(subscriptionStatus)
                        .subscription(fallbackDetails)
                        .build();
            }
            long durationMonths = 1;
            if (subscription.getEndAt() != null && subscription.getStartAt() != null) {
                durationMonths = java.time.temporal.ChronoUnit.MONTHS.between(subscription.getStartAt(),
                        subscription.getEndAt());
                if (durationMonths == 0)
                    durationMonths = 1;
            }
            Integer duration = (int) durationMonths;
            java.math.BigDecimal effectivePrice = java.math.BigDecimal.ZERO;
            PackageOption matchedOption = null;
            final Long assignedOptionId = subscription.getOptionId();
            if (pkg.getOptions() != null && assignedOptionId != null) {
                matchedOption = pkg.getOptions().stream()
                        .filter(o -> o.getId().equals(assignedOptionId))
                        .findFirst()
                        .orElse(null);
            }
            if (matchedOption == null && pkg.getOptions() != null) {
                matchedOption = pkg.getOptions().stream()
                        .filter(o -> o.getDurationMonths().equals(duration))
                        .findFirst()
                        .orElse(null);
            }
            if (matchedOption != null) {
                effectivePrice = PriceResolver.payablePrice(matchedOption);
            }
            var entitlementOpt = freezeEntitlementService != null ? freezeEntitlementService.getBySubscriptionId(subscription.getSubscriptionId()) : null;
            az.fitnest.order.model.entity.SubscriptionFreezeEntitlement entitlement = entitlementOpt != null ? entitlementOpt.orElse(null) : null;
            int budgetFreezeDays    = entitlement != null ? entitlement.getTotalDays()    : 0;
            int consumedFreezeDays  = entitlement != null ? entitlement.getConsumedDays() : 0;
            int reservedFreezeDays  = entitlement != null ? entitlement.getReservedDays() : 0;
            // Legacy cumulative budgets must not be exposed above the v1.2 tier cap.
            int tierLimit           = freezeTierPolicyProvider.getAllowedDays(pkg.getName());
            int totalFreezeDays     = tierLimit > 0 ? tierLimit : budgetFreezeDays;
            int availableFreezeDays = Math.min(totalFreezeDays,
                    Math.max(0, budgetFreezeDays - consumedFreezeDays - reservedFreezeDays));
            boolean canFreeze       = "ACTIVE".equalsIgnoreCase(subscription.getStatus()) && availableFreezeDays > 0;
            String rawStatus        = subscription.getStatus();

            Integer allowedFreezeDays = totalFreezeDays;
            Integer frozenDaysUsed = subscription.getFrozenDaysUsed() != null ? subscription.getFrozenDaysUsed() : consumedFreezeDays;
            Integer remainingFreezeDays = availableFreezeDays;
            Long optionId = matchedOption != null ? matchedOption.getId() : -1L;
            String localizedPackageName = translationService.getTranslatedValue("SUBSCRIPTIONPACKAGE",
                    pkg.getId().toString(), "name", lang);
            if (localizedPackageName == null || localizedPackageName.isEmpty())
                localizedPackageName = pkg.getName();

            java.util.List<az.fitnest.order.dto.PackageBenefitDto> benefitDtos = java.util.Collections.emptyList();
            if (pkg.getBenefits() != null && !pkg.getBenefits().isEmpty()) {
                benefitDtos = pkg.getBenefits().stream()
                        .map(b -> {
                            String ebId = pkg.getId() + "_" + b.getDescription();
                            String localizedBenefit = translationService.getTranslatedValue("PLANBENEFIT", ebId,
                                    "description", lang);
                            return az.fitnest.order.dto.PackageBenefitDto.builder()
                                    .description(localizedBenefit != null ? localizedBenefit : b.getDescription())
                                    .build();
                        })
                        .toList();
            }

            Integer bonusMonths = subscription.getBonusMonths() != null ? subscription.getBonusMonths() : 0;
            Integer paidDurationMonths = subscription.getPaidDurationMonths() != null ? subscription.getPaidDurationMonths() : duration;
            // durationMonths/durationLabel describe the PAID subscription (e.g. 3 months);
            // the gift is exposed separately via bonusMonths/totalMonths ("+1m gift"),
            // so the UI never merges them into a single total (e.g. "4 months").
            Integer displayDuration = paidDurationMonths;
            String durationLabel = translationService.getTranslatedValue("DURATION", displayDuration.toString(), "label",
                    lang);
            if (durationLabel == null || durationLabel.isEmpty())
                durationLabel = displayDuration + " ay";

            Integer totalMonths = paidDurationMonths + bonusMonths;
            
            // Build campaign label if campaign_id is present and bonus_months > 0
            String campaignLabel = resolveCampaignLabel(subscription.getCampaignId(), paidDurationMonths, bonusMonths, lang);
            
            LocalDate nextPaymentDueAt = subscription.getPaidUntil() != null ? subscription.getPaidUntil().toLocalDate() : (subscription.getEndAt() != null ? subscription.getEndAt().toLocalDate() : null);
            LocalDate serviceEndAt = subscription.getEndAt() != null ? subscription.getEndAt().toLocalDate() : null;
            az.fitnest.order.dto.CampaignConfirmationBannerDto confirmationBanner = buildConfirmationBanner(subscription, lang);

            SubscriptionDetailsDto details = SubscriptionDetailsDto.builder()
                    .subscriptionId(subscription.getSubscriptionId())
                    .packageId(pkg.getId().toString())
                    .packageName(localizedPackageName)
                    .durationMonths(displayDuration)
                    .durationLabel(durationLabel)
                    .effectivePrice(effectivePrice)
                    .currency(pkg.getCurrency())
                    .totalLimit(subscription.getTotalLimit())
                    .remainingLimit(subscription.getRemainingLimit())
                    .startAt(subscription.getStartAt() != null ? subscription.getStartAt().toLocalDate() : null)
                    .endAt(subscription.getEndAt() != null ? subscription.getEndAt().toLocalDate() : null)
                    .frozenAt(subscription.getFrozenAt() != null ? subscription.getFrozenAt().toLocalDate() : null)
                    .unfreezesAt(
                            subscription.getUnfreezesAt() != null ? subscription.getUnfreezesAt().toLocalDate() : null)
                    .frozenDaysUsed(frozenDaysUsed)
                    .allowedFreezeDays(allowedFreezeDays)
                    .remainingFreezeDays(Math.max(0, remainingFreezeDays))
                    .totalFreezeDays(totalFreezeDays)
                    .consumedFreezeDays(consumedFreezeDays)
                    .reservedFreezeDays(reservedFreezeDays)
                    .availableFreezeDays(availableFreezeDays)
                    .canFreeze(canFreeze)
                    .rawStatus(rawStatus)
                    .optionId(optionId)
                    .benefits(benefitDtos)
                    .automaticPaymentEnabled(Boolean.TRUE.equals(subscription.getAutoPaymentEnabled()))
                    .paidDurationMonths(paidDurationMonths)
                    .bonusMonths(bonusMonths)
                    .totalMonths(totalMonths)
                    .campaignLabel(campaignLabel)
                    .nextPaymentDueAt(nextPaymentDueAt)
                    .serviceEndAt(serviceEndAt)
                    .campaignConfirmationBanner(confirmationBanner)
                    .paymentMethod(subscription.getPaymentMethod())
                    .paymentProvider(subscription.getPurchasePaymentProvider())
                    .homeGymMode(homeGymLimits.generalLimitFirst()
                            && subscription.getEntryMode() == az.fitnest.order.model.enums.EntryMode.HOME_GYM)
                    .build();
            log.info("Returning latest subscription details for userId={}, subscriptionId={}", userId,
                    subscription.getSubscriptionId());
            return ActiveSubscriptionResponse.builder()
                    .status(subscriptionStatus)
                    .subscription(details)
                    .build();
        } catch (Exception ex) {
            log.error("Exception in getActiveSubscription for userId={}: {}", userId, ex.getMessage(), ex);
            ex.printStackTrace();
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public az.fitnest.order.dto.ActiveSubscriptionResponseV2 getActiveSubscriptionV2(Long userId) {
        ActiveSubscriptionResponse v1 = getActiveSubscription(userId);
        var coins = paymentGrpcClient.getCoinWallet(userId);
        return az.fitnest.order.dto.ActiveSubscriptionResponseV2.from(
                v1,
                coins.coinBalance(),
                coins.aznEquivalent(),
                coins.validityDate());
    }

    @Transactional(readOnly = true)
    public az.fitnest.order.dto.ActiveSubscriptionResponseV3 getActiveSubscriptionV3(Long userId) {
        String lang = UserContext.getCurrentLanguage();
        List<Subscription> allSubs = subscriptionRepository.findAllByUserIdOrderByStartAtDesc(userId);
        Subscription subscription = allSubs.stream()
                .filter(item -> !"CANCELLED".equals(item.getStatus()) && !"EXPIRED".equals(item.getStatus()))
                .findFirst()
                .orElse(null);

        if (subscription == null) {
            return az.fitnest.order.dto.ActiveSubscriptionResponseV3.none();
        }

        SubscriptionPackage pkg = packageRepository.findFullById(subscription.getPackageId()).orElse(null);
        String subscriptionName = null;
        Integer durationMonths = null;

        if (pkg != null) {
            subscriptionName = translationService.getTranslatedValue(
                    "SUBSCRIPTIONPACKAGE", pkg.getId().toString(), "name", lang);
            if (subscriptionName == null || subscriptionName.isBlank()) {
                subscriptionName = pkg.getName();
            }

            PackageOption matchedOption = null;
            if (pkg.getOptions() != null && subscription.getOptionId() != null) {
                matchedOption = pkg.getOptions().stream()
                        .filter(option -> option.getId().equals(subscription.getOptionId()))
                        .findFirst()
                        .orElse(null);
            }
            if (matchedOption != null && matchedOption.getDurationMonths() != null) {
                durationMonths = matchedOption.getDurationMonths();
            }
        }

        // planDurationMonths is the PAID duration (gift reported via bonusMonths);
        // never derive it from start/end (that range includes bonus months).
        if (durationMonths == null && subscription.getPaidDurationMonths() != null) {
            durationMonths = subscription.getPaidDurationMonths();
        }
        if (durationMonths == null && subscription.getStartAt() != null && subscription.getEndAt() != null) {
            long months = java.time.temporal.ChronoUnit.MONTHS.between(
                    subscription.getStartAt(), subscription.getEndAt());
            int total = months <= 0 ? 1 : (int) months;
            int bonus = subscription.getBonusMonths() != null ? subscription.getBonusMonths() : 0;
            durationMonths = Math.max(1, total - bonus);
        }

        String status = subscription.getStatus() == null
                ? "UNKNOWN"
                : subscription.getStatus().toUpperCase();

        Integer bonusMonths = subscription.getBonusMonths() != null ? subscription.getBonusMonths() : 0;
        Integer paidDurationMonths = subscription.getPaidDurationMonths() != null ? subscription.getPaidDurationMonths() : durationMonths;
        Integer totalMonths = (paidDurationMonths != null ? paidDurationMonths : 0) + bonusMonths;
        
        String campaignLabel = resolveCampaignLabel(subscription.getCampaignId(), paidDurationMonths, bonusMonths, lang);
        
        LocalDate nextPaymentDueAt = subscription.getPaidUntil() != null ? subscription.getPaidUntil().toLocalDate() : (subscription.getEndAt() != null ? subscription.getEndAt().toLocalDate() : null);
        LocalDate serviceEndAt = subscription.getEndAt() != null ? subscription.getEndAt().toLocalDate() : null;
        az.fitnest.order.dto.CampaignConfirmationBannerDto confirmationBanner = buildConfirmationBanner(subscription, lang);

        return az.fitnest.order.dto.ActiveSubscriptionResponseV3.builder()
                .subscriptionName(subscriptionName)
                .planDurationMonths(durationMonths)
                .status(status)
                .nextPaymentDueAt(nextPaymentDueAt)
                .paidDurationMonths(paidDurationMonths)
                .bonusMonths(bonusMonths)
                .totalMonths(totalMonths)
                .campaignLabel(campaignLabel)
                .serviceEndAt(serviceEndAt)
                .campaignConfirmationBanner(confirmationBanner)
                .build();
    }

    @Transactional(readOnly = true)
    public az.fitnest.order.dto.ActiveSubscriptionResponseV4 getActiveSubscriptionV4(Long userId) {
        az.fitnest.order.dto.ActiveSubscriptionResponseV3 v3 = getActiveSubscriptionV3(userId);
        if ("NONE".equals(v3.status())) {
            return az.fitnest.order.dto.ActiveSubscriptionResponseV4.none();
        }

        List<Subscription> allSubs = subscriptionRepository.findAllByUserIdOrderByStartAtDesc(userId);
        Subscription subscription = allSubs.stream()
                .filter(item -> !"CANCELLED".equals(item.getStatus()) && !"EXPIRED".equals(item.getStatus()))
                .findFirst()
                .orElse(null);

        Boolean autoRenew = subscription != null && Boolean.TRUE.equals(subscription.getAutoPaymentEnabled());
        String paymentProvider = subscription != null ? subscription.getPurchasePaymentProvider() : null;
        boolean isBnpl = paymentProvider != null && "ABB_BNPL".equalsIgnoreCase(paymentProvider);
        // bnpl_* only when the purchase rail is ABB BNPL (order id may exist for card rails too).
        String bnplOrderNumber = isBnpl && subscription != null ? subscription.getPurchasePaymentOrderId() : null;
        Integer bnplTerm = isBnpl && subscription != null ? subscription.getPurchaseBnplTerm() : null;

        return az.fitnest.order.dto.ActiveSubscriptionResponseV4.builder()
                .subscriptionName(v3.subscriptionName())
                .planDurationMonths(v3.planDurationMonths())
                .status(v3.status())
                .nextPaymentDueAt(v3.nextPaymentDueAt())
                .paidDurationMonths(v3.paidDurationMonths())
                .bonusMonths(v3.bonusMonths())
                .totalMonths(v3.totalMonths())
                .campaignLabel(v3.campaignLabel())
                .serviceEndAt(v3.serviceEndAt())
                .campaignConfirmationBanner(v3.campaignConfirmationBanner())
                .paymentProvider(paymentProvider)
                .bnplOrderNumber(bnplOrderNumber)
                .bnplTerm(bnplTerm)
                .autoRenewEnabled(autoRenew)
                .build();
    }

    private String resolveCampaignLabel(Long campaignId, Integer paidDurationMonths, Integer bonusMonths, String lang) {
        if (campaignId == null || bonusMonths == null || bonusMonths <= 0 || paidDurationMonths == null) {
            return null;
        }
        return campaignOfferRepository.findByCampaignIdAndBaseDurationMonths(campaignId, paidDurationMonths)
                .map(CampaignOffer::getId)
                .map(offerId -> translationService.getTranslatedValue("CAMPAIGNOFFER", offerId.toString(), "label", lang))
                .orElse(null);
    }

    private az.fitnest.order.dto.CampaignConfirmationBannerDto buildConfirmationBanner(Subscription subscription, String lang) {
        if (subscription != null && subscription.getBonusMonths() != null && subscription.getBonusMonths() > 0
                && subscription.getCampaignId() != null && subscription.getCampaignBannerDismissedAt() == null) {
            String idStr = subscription.getCampaignId().toString();
            String confirmTitle = translationService.getTranslatedValue("CAMPAIGN", idStr, "confirmTitle", lang);
            if (confirmTitle == null || confirmTitle.isBlank()) confirmTitle = subscription.getBonusMonths() + " ay hədiyyə";
            String confirmBody = translationService.getTranslatedValue("CAMPAIGN", idStr, "confirmBody", lang);
            if (confirmBody == null || confirmBody.isBlank()) confirmBody = "Kampaniya üzrə abunəlik müddətinə " + subscription.getBonusMonths() + " ay əlavə edildi";
            // Templates carry a {bonusMonths} placeholder (AZ/EN/RU) — always resolve it
            // so mobile receives ready text (e.g. "1 ay hədiyyə"), never raw braces.
            String bonusStr = subscription.getBonusMonths().toString();
            confirmTitle = confirmTitle.replace("{bonusMonths}", bonusStr);
            confirmBody = confirmBody.replace("{bonusMonths}", bonusStr);
            String campaignStatus = "EXPIRED";
            if (subscription.getCampaignId() != null && campaignRepository != null) {
                Optional<az.fitnest.order.model.entity.Campaign> campaignOpt = campaignRepository.findById(subscription.getCampaignId());
                if (campaignOpt.isPresent()) {
                    az.fitnest.order.model.entity.Campaign campaign = campaignOpt.get();
                    LocalDateTime bakuNow = campaignEligibilityService != null ? campaignEligibilityService.getBakuNow() : LocalDateTime.now();
                    boolean isActive = campaign.getStatus() == az.fitnest.order.model.entity.CampaignStatus.ACTIVE
                            && (campaign.getStartAt() == null || !bakuNow.isBefore(campaign.getStartAt()))
                            && (campaign.getEndAt() == null || !bakuNow.isAfter(campaign.getEndAt()));
                    campaignStatus = isActive ? "ACTIVE" : "EXPIRED";
                }
            }

            return az.fitnest.order.dto.CampaignConfirmationBannerDto.builder()
                    .campaignId(subscription.getCampaignId())
                    .bonusMonths(subscription.getBonusMonths())
                    .title(confirmTitle)
                    .body(confirmBody)
                    .campaignStatus(campaignStatus)
                    .build();
        }
        return null;
    }

    @Transactional
    public void freezeSubscription(Long userId) {
        List<Subscription> activeSubs = subscriptionRepository.findByUserIdAndStatus(userId, "ACTIVE");
        if (activeSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription sub = activeSubs.get(0);
        var eligibility = subscriptionFreezeService.getEligibility(userId, sub.getSubscriptionId());
        if (!eligibility.eligible()) {
            throw new az.fitnest.order.exception.BadRequestException(eligibility.reason());
        }
        var preview = subscriptionFreezeService.previewFreeze(userId, sub.getSubscriptionId(), eligibility.availableDays());
        // Legacy bridge: generate Idempotency-Key so commit does not reject null key
        String idempotencyKey = "legacy-freeze-" + userId + "-" + sub.getSubscriptionId() + "-" + java.util.UUID.randomUUID();
        subscriptionFreezeService.commitFreeze(userId, sub.getSubscriptionId(), new az.fitnest.order.dto.freeze.FreezeCommitRequest(preview.previewId()), idempotencyKey);
    }

    @Transactional
    public void unfreezeSubscription(Long userId) {
        List<Subscription> frozenSubs = subscriptionRepository.findByUserIdAndStatus(userId, "FROZEN");
        if (frozenSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_frozen_subscription");
        }
        Subscription sub = frozenSubs.get(0);
        var activeFreeze = subscriptionFreezeRepository.findBySubscriptionIdAndStatus(sub.getSubscriptionId(), az.fitnest.order.model.enums.FreezeStatus.ACTIVE)
                .orElseThrow(() -> new az.fitnest.order.exception.ResourceNotFoundException("error.freeze.not_frozen"));
        String idempotencyKey = "legacy-resume-" + userId + "-" + activeFreeze.getId() + "-" + java.util.UUID.randomUUID();
        subscriptionFreezeService.resumeCommit(userId, activeFreeze.getId(), null, idempotencyKey);
    }

    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void autoFinishExpiredSubscriptions() {
        LocalDateTime now = LocalDateTime.now();
        List<String> statuses = List.of("ACTIVE");
        List<Subscription> expiredSubs = subscriptionRepository.findByStatusInAndEndAtBefore(statuses, now);
        for (Subscription subscription : expiredSubs) {
            subscription.setStatus("EXPIRED");
            subscriptionRepository.save(subscription);
            // user-backend admin Bitmiş/Aktiv caches listen for EXPIRED — without this they stay stale until TTL.
            subscriptionEventPublisher.publishSubscriptionEvent(
                    subscription.getUserId(), "EXPIRED", subscription.getSubscriptionId());
            log.info("Auto-expired subscription {} for user {} (endAt={})", subscription.getSubscriptionId(),
                    subscription.getUserId(), subscription.getEndAt());
        }
        if (!expiredSubs.isEmpty()) {
            log.info("Auto-expired {} subscriptions.", expiredSubs.size());
        }
    }

    @Scheduled(cron = "0 0 0 1 * ?")
    @Transactional
    public void monthlyFreezeAllowanceReset() {
        LocalDateTime now = LocalDateTime.now();
        String month = YearMonth.from(now).toString();
        log.info("Starting monthly freeze allowance reset for {} at {}", month, now);

        // Multi-month subscriptions get a fresh allowance each calendar month,
        // including while frozen (the active freeze's reserved days are kept).
        List<Subscription> activeSubs = subscriptionRepository.findByStatusIn(List.of("ACTIVE", "FROZEN"));
        int reset = 0;

        for (Subscription sub : activeSubs) {
            if (sub.getOptionId() == null) {
                continue;
            }

            SubscriptionPackage pkg = packageRepository.findById(sub.getPackageId()).orElse(null);
            if (pkg == null || pkg.getOptions() == null) {
                continue;
            }

            PackageOption option = pkg.getOptions().stream()
                    .filter(o -> o.getId().equals(sub.getOptionId()))
                    .findFirst()
                    .orElse(null);
            if (option == null || option.getDurationMonths() <= 1) {
                continue;
            }

            if (sub.getEndAt() != null && sub.getEndAt().isBefore(now)) {
                continue;
            }

            try {
                int allowance = freezeTierPolicyProvider.getAllowedDays(pkg.getName());
                if (allowance > 0 && freezeEntitlementService.resetMonthlyAllowance(
                        sub.getSubscriptionId(), allowance, month)) {
                    reset++;
                    log.debug("Reset freeze allowance for subscriptionId={}: month={}, days={}",
                            sub.getSubscriptionId(), month, allowance);
                }
            } catch (Exception e) {
                log.error("Failed to reset freeze allowance for subscription {}: {}",
                        sub.getSubscriptionId(), e.getMessage());
            }
        }

        log.info("Monthly freeze allowance reset for {} completed. Reset {} subscriptions.", month, reset);
    }

    @Scheduled(cron = "0 0 1 * * *")
    @Transactional
    public void autoRenewSubscriptions() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime tomorrow = now.plusDays(1);

        List<Subscription> eligibleSubs = subscriptionRepository.findByStatusAndAutoPaymentEnabledAndEndAtBetween(
                "ACTIVE", true, now, tomorrow);

        log.info("Checking {} subscriptions for auto-renewal", eligibleSubs.size());

        for (Subscription sub : eligibleSubs) {
            try {
                processAutoRenewal(sub);
            } catch (Exception e) {
                log.error("Failed to auto-renew subscription {} for user {}: {}",
                        sub.getSubscriptionId(), sub.getUserId(), e.getMessage());
                notificationGrpcClient.sendPushNotification(sub.getUserId(),
                        "Subscription Renewal Failed",
                        "We couldn't renew your subscription. Please check your payment method.");
            }
        }
    }

    private void processAutoRenewal(Subscription sub) {
        Long userId = sub.getUserId();
        List<az.fitnest.payment.grpc.UserCardDto> cards = paymentGrpcClient.getUserCards(userId);

        if (cards.isEmpty()) {
            throw new RuntimeException("No saved cards found for user");
        }

        String cardId = cards.get(0).getCardId();
        var paymentResult = paymentGrpcClient.payWithCard(userId, cardId, sub.getPackageId(), sub.getOptionId());

        if ("success".equalsIgnoreCase(paymentResult.getStatus())) {
            renewSubscription(sub);
            notificationGrpcClient.sendPushNotification(userId,
                    "Subscription Renewed",
                    "Your subscription has been automatically renewed successfully.");
            log.info("Successfully auto-renewed subscription {} for user {}", sub.getSubscriptionId(), userId);
        } else {
            throw new RuntimeException("Payment failed: " + paymentResult.getMessage());
        }
    }

    @Transactional
    public void disableAutoPayment(Long userId) {
        List<Subscription> activeSubs = subscriptionRepository.findByUserIdAndStatus(userId, "ACTIVE");
        if (activeSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription sub = activeSubs.get(0);
        sub.setAutoPaymentEnabled(false);
        subscriptionRepository.save(sub);
        log.info("Disabled auto-payment for user {}, subscription ID: {}", userId, sub.getSubscriptionId());
    }

    @Transactional
    public void enableAutoPayment(Long userId) {
        List<Subscription> activeSubs = subscriptionRepository.findByUserIdAndStatus(userId, "ACTIVE");
        if (activeSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription sub = activeSubs.get(0);

        PackageOption option = packageRepository.findById(sub.getPackageId())
                .flatMap(pkg -> pkg.getOptions().stream().filter(o -> o.getId().equals(sub.getOptionId())).findFirst())
                .orElseThrow(() -> new az.fitnest.order.exception.ResourceNotFoundException(
                        "error.duration_config_not_found"));

        if (option.getDurationMonths() != 1) {
            throw new az.fitnest.order.exception.BadRequestException("error.auto_payment_only_for_1_month");
        }

        sub.setAutoPaymentEnabled(true);
        subscriptionRepository.save(sub);
        log.info("Enabled auto-payment for user {}, subscription ID: {}", userId, sub.getSubscriptionId());
    }



    private void renewSubscription(Subscription current) {
        current.setStatus("FINISHED");
        subscriptionRepository.save(current);
        subscriptionEventPublisher.publishSubscriptionEvent(current.getUserId(), "FINISHED",
                current.getSubscriptionId());

        SubscriptionPackage pkg = packageRepository.findById(current.getPackageId())
                .orElseThrow(() -> new RuntimeException("Package not found"));
        PackageOption option = pkg.getOptions().stream()
                .filter(o -> o.getId().equals(current.getOptionId()))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("Option not found"));

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime endAt = now.plusMonths(option.getDurationMonths());

        Subscription next = new Subscription();
        next.setUserId(current.getUserId());
        next.setPackageId(current.getPackageId());
        next.setOptionId(current.getOptionId());
        Integer renewLimit = option.getEntryLimit() != null ? option.getEntryLimit() : pkg.getEntryLimit();
        next.setStatus(renewLimit != null && renewLimit == 0 ? "FINISHED" : "ACTIVE");
        next.setStartAt(now);
        next.setEndAt(endAt);
        next.setTotalLimit(renewLimit);
        next.setRemainingLimit(renewLimit);
        next.setFrozenDaysUsed(0);
        next.setAllowedFreezeDays(0);
        next.setAutoPaymentEnabled(true);

        Subscription saved = subscriptionRepository.save(next);
        subscriptionEventPublisher.publishSubscriptionEvent(saved.getUserId(), "ASSIGNED", saved.getSubscriptionId());

        freezeEntitlementService.createForSubscription(
                saved, pkg.getName(), freezeTierPolicyProvider.getPolicyVersion());
    }

    @Transactional
    public az.fitnest.order.dto.AdminAssignSubscriptionResponse assignSubscriptionToUser(
            az.fitnest.order.dto.AdminAssignSubscriptionRequest request) {

        SubscriptionPackage pkg = packageRepository.findById(request.planId())
                .orElseThrow(() -> new az.fitnest.order.exception.ResourceNotFoundException("error.plan_not_found"));

        if (pkg.getIsActive() == null || !pkg.getIsActive()) {
            throw new az.fitnest.order.exception.BadRequestException("error.target_plan_inactive");
        }

        PackageOption option = pkg.getOptions().stream()
                .filter(o -> o.getId().equals(request.optionId()))
                .findFirst()
                .orElseThrow(() -> new az.fitnest.order.exception.ResourceNotFoundException(
                        "error.duration_config_not_found"));

        LocalDateTime now = LocalDateTime.now(campaignEligibilityService.getBakuZone());

        az.fitnest.order.dto.BonusDecision decision;
        if (Boolean.TRUE.equals(request.applyCampaign())) {
            decision = campaignEligibilityService.resolve(request.userId(), request.planId(), option.getDurationMonths(), az.fitnest.order.dto.PurchaseKind.NEW_PURCHASE, now);
        } else {
            decision = az.fitnest.order.dto.BonusDecision.notApplied(option.getDurationMonths());
        }

        List<Subscription> toFinish = subscriptionRepository.findByUserIdAndStatusOrderByStartAtDesc(request.userId(),
                "ACTIVE");
        toFinish.addAll(subscriptionRepository.findByUserIdAndStatusOrderByStartAtDesc(request.userId(), "FINISHED"));
        toFinish.addAll(subscriptionRepository.findByUserIdAndStatusOrderByStartAtDesc(request.userId(), "FROZEN"));
        toFinish.addAll(subscriptionRepository.findByUserIdAndStatusOrderByStartAtDesc(request.userId(), "PENDING"));

        // If there is a current ACTIVE/FROZEN subscription, the new one must start from its
        // effective end (freeze-extended end for FROZEN). This prevents parallel active
        // subscriptions and preserves the remaining time of the current plan.
        LocalDateTime anchor = toFinish.stream()
                .filter(s -> s != null && s.getStatus() != null)
                .filter(s -> {
                    String st = s.getStatus().trim().toUpperCase();
                    return "ACTIVE".equals(st) || "FROZEN".equals(st);
                })
                .map(this::effectiveSubscriptionEnd)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .filter(end -> end.isAfter(now))
                .orElse(now);

        for (Subscription existing : toFinish) {
            if (!"CANCELLED".equals(existing.getStatus()) && !"EXPIRED".equals(existing.getStatus())
                    && !"FINISHED".equals(existing.getStatus())) {
                freezeFinalizeService.terminateActive(existing.getSubscriptionId(), "ASSIGN");
                existing.setStatus("FINISHED");
                existing.setFrozenAt(null);
                existing.setUnfreezesAt(null);
                subscriptionRepository.save(existing);
                log.info("Set previous subscription {} for user {} to FINISHED", existing.getSubscriptionId(),
                        request.userId());
                subscriptionEventPublisher.publishSubscriptionEvent(request.userId(), "FINISHED",
                        existing.getSubscriptionId());
            }
        }

        LocalDateTime paidUntil = anchor.plusMonths(option.getDurationMonths());
        LocalDateTime endAt = anchor.plusMonths(option.getDurationMonths() + decision.getBonusMonths());

        Integer baseLimit = option.getEntryLimit() != null ? option.getEntryLimit() : pkg.getEntryLimit();
        // October campaign: bonus months add visits at the same monthly rate
        // (e.g. 3-month plan with 36 visits + 1 bonus month = 48 total).
        Integer entryLimit = baseLimit;
        if (baseLimit != null && option.getDurationMonths() != null && option.getDurationMonths() > 0
                && decision.getBonusMonths() > 0) {
            int monthlyRate = baseLimit / option.getDurationMonths();
            entryLimit = baseLimit + monthlyRate * decision.getBonusMonths();
        }
        Integer freezeDays = 0;

        Subscription subscription = new Subscription();
        subscription.setUserId(request.userId());
        subscription.setPackageId(request.planId());
        subscription.setOptionId(option.getId());
        if (entryLimit != null && entryLimit == 0) {
            subscription.setStatus("FINISHED");
        } else {
            subscription.setStatus("ACTIVE");
        }
        subscription.setStartAt(anchor);
        subscription.setEndAt(endAt);
        subscription.setPaidDurationMonths(option.getDurationMonths());
        subscription.setBonusMonths(decision.getBonusMonths());
        subscription.setPaidUntil(paidUntil);
        if (decision.isApplied()) {
            subscription.setCampaignId(decision.getCampaignId());
        }
        subscription.setTotalLimit(entryLimit);
        subscription.setRemainingLimit(entryLimit);
        subscription.setFrozenDaysUsed(0);
        subscription.setAllowedFreezeDays(freezeDays);
        if (request.autoPaymentEnabled() != null && request.autoPaymentEnabled()) {
            if (option.getDurationMonths() != 1) {
                throw new az.fitnest.order.exception.BadRequestException("error.auto_payment_only_for_1_month");
            }
            subscription.setAutoPaymentEnabled(true);
        } else {
            subscription.setAutoPaymentEnabled(false);
        }

        if (request.purchasePaymentProvider() != null && !request.purchasePaymentProvider().isBlank()) {
            subscription.setPurchasePaymentProvider(request.purchasePaymentProvider().trim());
        }
        if (request.purchasePaymentOrderId() != null && !request.purchasePaymentOrderId().isBlank()) {
            subscription.setPurchasePaymentOrderId(request.purchasePaymentOrderId().trim());
        }
        if (request.purchaseBnplTerm() != null && request.purchaseBnplTerm() > 0) {
            subscription.setPurchaseBnplTerm(request.purchaseBnplTerm());
        }
        subscription.setPaymentMethod(normalizeAdminPaymentMethod(request.paymentMethod()));

        Subscription saved = subscriptionRepository.save(subscription);

        if (decision.isApplied()) {
            try {
                az.fitnest.order.model.entity.UserCampaignRedemption redemption = new az.fitnest.order.model.entity.UserCampaignRedemption();
                redemption.setUserId(request.userId());
                redemption.setCampaignId(decision.getCampaignId());
                redemption.setSubscriptionId(saved.getSubscriptionId());
                redemption.setRedeemedAt(now);
                userCampaignRedemptionRepository.save(redemption);
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                log.warn("Redemption unique constraint race for user {} campaign {}. Fallback bonus=0", request.userId(), decision.getCampaignId());
                saved.setBonusMonths(0);
                saved.setCampaignId(null);
                saved.setEndAt(paidUntil);
                saved = subscriptionRepository.save(saved);
                decision = az.fitnest.order.dto.BonusDecision.notApplied(option.getDurationMonths());
            }
        }

        log.info("Assigned plan {} option {} (duration={} months, bonus={}) to user {}, subscriptionId={}",
                pkg.getName(), option.getId(), option.getDurationMonths(), saved.getBonusMonths(), request.userId(), saved.getSubscriptionId());
        subscriptionEventPublisher.publishSubscriptionEvent(request.userId(), "ASSIGNED", saved.getSubscriptionId());

        var freezeEntitlement = freezeEntitlementService.createForSubscription(
                saved, pkg.getName(), freezeTierPolicyProvider.getPolicyVersion());
        if (freezeEntitlement != null) {
            // Keep the deprecated subscriptions column at 0; expose the real
            // policy-backed allowance to clients from the entitlement instead.
            freezeDays = freezeEntitlement.getTotalDays();
        }

        return az.fitnest.order.dto.AdminAssignSubscriptionResponse.builder()
                .subscriptionId(saved.getSubscriptionId())
                .userId(saved.getUserId())
                .planId(saved.getPackageId())
                .planName(pkg.getName())
                .optionId(option.getId())
                .durationMonths(option.getDurationMonths())
                .status(saved.getStatus())
                .startAt(saved.getStartAt().toLocalDate())
                .endAt(saved.getEndAt().toLocalDate())
                .totalLimit(saved.getTotalLimit())
                .remainingLimit(saved.getRemainingLimit())
                .allowedFreezeDays(freezeDays)
                .bonusMonths(saved.getBonusMonths())
                .campaignApplied(decision.isApplied())
                .campaignId(saved.getCampaignId())
                .build();
    }

    /** Ends every ACTIVE freeze of the user (and FROZEN subscriptions). Legacy user-wide gRPC path. */
    public void terminateActiveFreezesForUser(Long userId, String reason) {
        subscriptionFreezeRepository.findByUserIdAndStatus(userId, az.fitnest.order.model.enums.FreezeStatus.ACTIVE)
                .stream()
                .map(az.fitnest.order.model.entity.SubscriptionFreeze::getSubscriptionId)
                .distinct()
                .forEach(subId -> freezeFinalizeService.terminateActive(subId, reason));
        subscriptionRepository.findByUserIdAndStatus(userId, "FROZEN")
                .forEach(sub -> freezeFinalizeService.terminateActive(sub.getSubscriptionId(), reason));
    }

    /** Subscriptions bought with this payment order; empty for legacy rows without the order id. */
    @Transactional(readOnly = true)
    public List<Long> findPurchasedSubscriptionIds(String provider, String orderId) {
        List<Long> ids = provider == null || provider.isBlank()
                ? List.of() : subscriptionRepository.findIdsByPurchasePayment(provider, orderId);
        return ids.isEmpty() ? subscriptionRepository.findIdsByPurchasePaymentOrderId(orderId) : ids;
    }

    @Transactional
    public void revokeCampaignBonusForRefund(Long subscriptionId, Long userId) {
        if (subscriptionId != null && subscriptionId > 0) {
            subscriptionRepository.findById(subscriptionId).ifPresent(sub -> {
                userCampaignRedemptionRepository.deleteBySubscriptionId(sub.getSubscriptionId());
                if (sub.getPaidUntil() != null) {
                    sub.setEndAt(sub.getPaidUntil());
                }
                sub.setBonusMonths(0);
                sub.setCampaignId(null);
                subscriptionRepository.save(sub);
                log.info("Revoked campaign bonus for subscriptionId={} due to refund", sub.getSubscriptionId());
            });
        } else if (userId != null && userId > 0) {
            List<Subscription> subs = subscriptionRepository.findByUserIdAndStatusIn(userId, List.of("ACTIVE", "FROZEN", "FINISHED"));
            for (Subscription sub : subs) {
                if (sub.getCampaignId() != null) {
                    userCampaignRedemptionRepository.deleteBySubscriptionId(sub.getSubscriptionId());
                    if (sub.getPaidUntil() != null) {
                        sub.setEndAt(sub.getPaidUntil());
                    }
                    sub.setBonusMonths(0);
                    sub.setCampaignId(null);
                    subscriptionRepository.save(sub);
                    log.info("Revoked campaign bonus for user {} subscriptionId={} due to refund", userId, sub.getSubscriptionId());
                }
            }
        }
    }

    @Transactional
    public void revokeSubscription(Long userId) {
        List<Subscription> activeSubs = subscriptionRepository.findByUserIdAndStatus(userId, "ACTIVE");
        activeSubs.addAll(subscriptionRepository.findByUserIdAndStatus(userId, "FROZEN"));
        if (activeSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription subscription = activeSubs.stream()
                .max((a, b) -> {
                    if (a.getEndAt() != null && b.getEndAt() != null) {
                        return a.getEndAt().compareTo(b.getEndAt());
                    } else if (a.getEndAt() != null) {
                        return 1;
                    } else if (b.getEndAt() != null) {
                        return -1;
                    } else if (a.getStartAt() != null && b.getStartAt() != null) {
                        return a.getStartAt().compareTo(b.getStartAt());
                    } else {
                        return 0;
                    }
                })
                .get();

        freezeFinalizeService.terminateActive(subscription.getSubscriptionId(), "REVOKE");

        subscription.setStatus("CANCELLED");
        subscription.setFrozenAt(null);
        subscription.setUnfreezesAt(null);
        subscriptionRepository.save(subscription);
        log.info("Admin revoked subscription {} for user {}", subscription.getSubscriptionId(), userId);
        subscriptionEventPublisher.publishSubscriptionEvent(userId, "REVOKED", subscription.getSubscriptionId());
    }

    /**
     * Full refund of a purchase: cancels only the subscription bought with that order.
     * Safe to repeat; returns the matching ids even when they are already closed, so a
     * redelivered event can finish the caller's remaining refund steps.
     */
    @Transactional
    public List<Long> cancelForRefundedPurchase(String provider, String orderId) {
        List<Long> ids = subscriptionRepository.findIdsByPurchasePayment(provider, orderId);
        for (Long id : ids) {
            // Runs in its own transaction and locks the row, so it must come before our lock.
            freezeFinalizeService.terminateActive(id, "PAYMENT_REFUND_CANCEL");
            Subscription sub = subscriptionRepository.findByIdForUpdate(id).orElse(null);
            // FINISHED is cancelled too: restoring a reserved visit would make it ACTIVE again.
            if (sub == null || List.of("CANCELLED", "EXPIRED").contains(sub.getStatus())) {
                continue;
            }
            revokeCampaignBonusForRefund(id, null);
            sub.setStatus("CANCELLED");
            sub.setAutoPaymentEnabled(false);
            sub.setFrozenAt(null);
            sub.setUnfreezesAt(null);
            subscriptionRepository.save(sub);
            subscriptionEventPublisher.publishSubscriptionEvent(sub.getUserId(), "CANCELLED", id);
            log.info("Cancelled subscription {} after full refund of {} order {}", id, provider, orderId);
        }
        return ids;
    }

    @Transactional
    public void removeAllSubscriptionsOfUser(Long userId) {
        // Collect candidate IDs with cheap reads first, then lock + mutate each row.
        // Row-level locking serializes concurrent writers (the auto-finish cron runs every
        // second, admins may double-submit), so the version check at flush cannot go stale.
        List<Long> ids = new ArrayList<>();
        for (String status : List.of("ACTIVE", "FINISHED", "FROZEN", "PENDING")) {
            subscriptionRepository.findByUserIdAndStatusOrderByStartAtDesc(userId, status)
                    .stream().map(Subscription::getSubscriptionId).forEach(ids::add);
        }
        for (Long id : ids) {
            Optional<Subscription> locked = subscriptionRepository.findByIdForUpdate(id);
            if (locked.isEmpty()) {
                continue;
            }
            Subscription sub = locked.get();
            if ("CANCELLED".equals(sub.getStatus()) || "EXPIRED".equals(sub.getStatus())) {
                continue;
            }
            freezeFinalizeService.terminateActive(sub.getSubscriptionId(), "REVOKE");
            sub.setStatus("CANCELLED");
            sub.setFrozenAt(null);
            sub.setUnfreezesAt(null);
            subscriptionRepository.save(sub);
            subscriptionEventPublisher.publishSubscriptionEvent(userId, "CANCELLED", sub.getSubscriptionId());
        }
    }

    public List<Long> getUserIdsByPackageId(Long packageId) {
        return subscriptionRepository.findByPackageId(packageId)
                .stream()
                .map(Subscription::getUserId)
                .toList();
    }

    public List<Long> getUserIdsByDurationMonths(int durationMonths) {
        return subscriptionRepository.findUserIdsByDurationMonths(durationMonths);
    }

    public List<Long> getUserIdsByType(String type) {
        LocalDateTime now = LocalDateTime.now();
        return switch (type.toLowerCase()) {
            case "all" -> subscriptionRepository.findAllUserIds();
            case "active" -> subscriptionRepository.findByStatusIn(List.of("ACTIVE", "FROZEN")).stream()
                    .map(Subscription::getUserId)
                    .distinct()
                    .toList();
            case "expired" -> subscriptionRepository.findByStatus("EXPIRED").stream()
                    .map(Subscription::getUserId)
                    .distinct()
                    .toList();
            case "upgraded" -> subscriptionRepository.findByIsUpgraded(true).stream()
                    .map(Subscription::getUserId)
                    .distinct()
                    .toList();
            case "last_7_days" -> subscriptionRepository.findByStatusInAndEndAtBetween(
                    List.of("ACTIVE", "FROZEN"), now, now.plusDays(7)).stream()
                    .map(Subscription::getUserId)
                    .distinct()
                    .toList();
            default -> List.of();
        };
    }

    public List<Long> getFilteredUserIds(az.fitnest.order.grpc.GetFilteredUserIdsRequest request) {
        String sortBy = request.getSortBy();
        boolean hasSort = sortBy != null && !sortBy.isEmpty();

        StringBuilder jpql = new StringBuilder();
        if (hasSort) {
            jpql.append("SELECT s.userId FROM Subscription s");
        } else {
            jpql.append("SELECT DISTINCT s.userId FROM Subscription s");
        }

        if (request.getDurationMonths() != 0) {
            jpql.append(" JOIN PackageOption o ON s.optionId = o.id");
        }

        List<String> whereClauses = new java.util.ArrayList<>();
        java.util.Map<String, Object> parameters = new java.util.HashMap<>();

        if (request.getPackageId() != 0) {
            whereClauses.add("s.packageId = :packageId");
            parameters.put("packageId", request.getPackageId());
        }

        if (request.getDurationMonths() != 0) {
            whereClauses.add("o.durationMonths = :durationMonths");
            parameters.put("durationMonths", request.getDurationMonths());
        }

        String status = request.getSubscriptionStatus();
        if (status != null && !status.isEmpty()) {
            LocalDateTime now = LocalDateTime.now();
            switch (status.toUpperCase()) {
                case "ACTIVE":
                    // Same rule as the dashboard: the hourly expiry job may not have run yet.
                    whereClauses.add("s.status = 'ACTIVE'");
                    whereClauses.add("s.startAt <= :now AND (s.endAt IS NULL OR s.endAt > :now)");
                    parameters.put("now", now);
                    break;
                case "FROZEN":
                    whereClauses.add("s.status = 'FROZEN'");
                    break;
                case "FINISHED":
                    // Bitmiş = users whose membership ended and who do not currently hold
                    // ACTIVE/FROZEN. Renewal finishes the old row and creates a new ACTIVE one —
                    // without this exclusion those users appear in both Bitmiş and Aktiv.
                    // An ACTIVE row past its end counts as ended too: the hourly expiry job may not
                    // have run yet, and the ACTIVE filter above already leaves it out.
                    whereClauses.add("(s.status IN ('FINISHED', 'EXPIRED', 'CANCELLED') "
                            + "OR (s.status = 'ACTIVE' AND s.endAt IS NOT NULL AND s.endAt <= :now))");
                    whereClauses.add(
                            "NOT EXISTS (SELECT 1 FROM Subscription s2 WHERE s2.userId = s.userId "
                                    + "AND (s2.status = 'FROZEN' OR (s2.status = 'ACTIVE' "
                                    + "AND (s2.endAt IS NULL OR s2.endAt > :now))))");
                    parameters.put("now", now);
                    break;
                case "LAST_7_DAYS":
                    whereClauses.add("s.status IN ('ACTIVE', 'FROZEN')");
                    whereClauses.add("s.endAt BETWEEN :now AND :endAtLimit");
                    parameters.put("now", now);
                    parameters.put("endAtLimit", now.plusDays(7));
                    break;
            }
        } else if (request.getPackageId() != 0 || request.getDurationMonths() != 0) {
            // Picking a plan or a duration means "who holds it now": active (and not past its end) or frozen.
            // Ended rows only show when the admin asks for them with a status filter (e.g. Bitmiş).
            whereClauses.add("((s.status = 'ACTIVE' AND s.startAt <= :now AND (s.endAt IS NULL OR s.endAt > :now)) "
                    + "OR s.status = 'FROZEN')");
            parameters.put("now", LocalDateTime.now());
        } else if ("FINISH_DATE_ASC".equalsIgnoreCase(sortBy) || "FINISH_DATE_DESC".equalsIgnoreCase(sortBy)) {
            whereClauses.add("s.status IN ('ACTIVE', 'FROZEN')");
        }

        if (!whereClauses.isEmpty()) {
            jpql.append(" WHERE ").append(String.join(" AND ", whereClauses));
        }

        if (hasSort) {
            jpql.append(" GROUP BY s.userId");
            if ("FINISH_DATE_ASC".equalsIgnoreCase(sortBy)) {
                jpql.append(" ORDER BY MIN(s.endAt) ASC NULLS LAST");
            } else if ("FINISH_DATE_DESC".equalsIgnoreCase(sortBy)) {
                jpql.append(" ORDER BY MAX(s.endAt) DESC NULLS LAST");
            }
        }

        var query = entityManager.createQuery(jpql.toString(), Long.class);
        for (var entry : parameters.entrySet()) {
            query.setParameter(entry.getKey(), entry.getValue());
        }

        return query.getResultList();
    }

    public az.fitnest.order.grpc.SubscriptionStatisticsResponse getSubscriptionStatistics() {
        LocalDateTime now = LocalDateTime.now();
        long activeOrFrozen = subscriptionRepository.countByStatusIn(List.of("ACTIVE", "FROZEN"));
        long finished = subscriptionRepository.countByStatus("FINISHED");
        long last7Days = subscriptionRepository.countByStatusInAndEndAtBetween(List.of("ACTIVE", "FROZEN"), now,
                now.plusDays(7));

        return az.fitnest.order.grpc.SubscriptionStatisticsResponse.newBuilder()
                .setUsersActiveOrFrozen(activeOrFrozen)
                .setUsersFinished(finished)
                .setUsersLast7Days(last7Days)
                .build();
    }

    @Transactional(readOnly = true)
    public az.fitnest.order.dto.AdminUserSubscriptionResponse getUserSubscriptionDetail(Long userId) {
        log.info("Fetching user subscription detail for admin. User ID: {}", userId);

        Subscription sub = resolveCurrentSubscriptionForAdmin(userId);
        checkLazyFinalize(sub);

        SubscriptionPackage pkg = packageRepository.findById(sub.getPackageId())
                .orElseThrow(() -> new az.fitnest.order.exception.ResourceNotFoundException("error.plan_not_found"));

        PackageOption option = pkg.getOptions().stream()
                .filter(o -> o.getId().equals(sub.getOptionId()))
                .findFirst()
                .orElse(null);

        var entitlementOpt = freezeEntitlementService != null
                ? freezeEntitlementService.getBySubscriptionId(sub.getSubscriptionId())
                : Optional.<az.fitnest.order.model.entity.SubscriptionFreezeEntitlement>empty();
        int budgetFreezeDays = entitlementOpt.map(az.fitnest.order.model.entity.SubscriptionFreezeEntitlement::getTotalDays).orElse(0);
        int consumedFreezeDays = entitlementOpt.map(az.fitnest.order.model.entity.SubscriptionFreezeEntitlement::getConsumedDays).orElse(0);
        int reservedFreezeDays = entitlementOpt.map(az.fitnest.order.model.entity.SubscriptionFreezeEntitlement::getReservedDays).orElse(0);
        int tierLimit = freezeTierPolicyProvider.getAllowedDays(pkg.getName());
        int totalFreezeDays = tierLimit > 0 ? tierLimit : budgetFreezeDays;
        int availableFreezeDays = Math.min(totalFreezeDays,
                Math.max(0, budgetFreezeDays - consumedFreezeDays - reservedFreezeDays));

        var activeFreeze = subscriptionFreezeRepository
                .findBySubscriptionIdAndStatus(sub.getSubscriptionId(), az.fitnest.order.model.enums.FreezeStatus.ACTIVE);
        boolean currentlyFrozen = "FROZEN".equalsIgnoreCase(sub.getStatus()) || activeFreeze.isPresent();
        boolean canFreeze = !currentlyFrozen
                && "ACTIVE".equalsIgnoreCase(sub.getStatus())
                && availableFreezeDays > 0
                && (sub.getEndAt() == null || sub.getEndAt().isAfter(LocalDateTime.now()));

        return az.fitnest.order.dto.AdminUserSubscriptionResponse.builder()
                .subscriptionId(sub.getSubscriptionId())
                .packageId(sub.getPackageId())
                .packageName(pkg.getName())
                .optionId(sub.getOptionId())
                .optionDuration(option != null ? option.getDurationMonths() : null)
                .price(option != null ? option.getPriceStandard() : pkg.getPrice())
                .discountedPrice(option != null ? option.getPriceDiscounted() : null)
                .startDate(sub.getStartAt())
                .endDate(sub.getEndAt())
                .totalEntryLimit(sub.getTotalLimit())
                .userRemainingLimit(sub.getRemainingLimit())
                .status(sub.getStatus())
                .currentlyFrozen(currentlyFrozen)
                .activeFreezeId(activeFreeze.map(az.fitnest.order.model.entity.SubscriptionFreeze::getId).orElse(null))
                .frozenAt(sub.getFrozenAt())
                .unfreezesAt(sub.getUnfreezesAt())
                .totalFreezeDays(totalFreezeDays)
                .consumedFreezeDays(consumedFreezeDays)
                .reservedFreezeDays(reservedFreezeDays)
                .availableFreezeDays(availableFreezeDays)
                .canFreeze(canFreeze)
                .paymentMethod(resolveDisplayPaymentMethod(sub))
                .build();
    }

    /**
     * Admin-facing payment method. Only ABB BNPL and Birbank - Böl ödə are tracked.
     * A manual assign-time value wins; otherwise the purchase rail is mapped, and the
     * latest SUCCESS payment is used as a last resort.
     */
    private String resolveDisplayPaymentMethod(Subscription subscription) {
        if (subscription == null) {
            return null;
        }
        String manual = normalizeExistingPaymentMethod(subscription.getPaymentMethod());
        if (manual != null && ADMIN_PAYMENT_METHODS.contains(manual)) {
            return manual;
        }
        String provider = normalizeExistingPaymentMethod(subscription.getPurchasePaymentProvider());
        if ("ABB_BNPL".equals(provider)) {
            return "ABB_BNPL";
        }
        if ("KAPITAL_BOL_ODE".equals(provider) || "BIRBANK_BOL_ODE".equals(provider)) {
            return "BIRBANK_BOL_ODE";
        }
        String detected = normalizeExistingPaymentMethod(
                paymentGrpcClient.getLatestPaymentMethod(subscription.getUserId()));
        return (detected != null && ADMIN_PAYMENT_METHODS.contains(detected)) ? detected : null;
    }

    /** Validates the optional admin-selected payment method; blank maps to null. */
    private String normalizeAdminPaymentMethod(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        if (!MANUAL_PAYMENT_METHODS.contains(normalized)) {
            throw new az.fitnest.order.exception.BadRequestException("error.invalid_payment_method");
        }
        return normalized;
    }

    private String normalizeExistingPaymentMethod(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * Prefer ACTIVE/FROZEN over PENDING/FINISHED when multiple non-cancelled rows exist
     * (latest start_at alone can hide a frozen/active plan behind a queued upgrade).
     */
    private Subscription resolveCurrentSubscriptionForAdmin(Long userId) {
        List<Subscription> allSubs = subscriptionRepository.findAllByUserIdOrderByStartAtDesc(userId);
        if (allSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_subscription_found");
        }
        Optional<Subscription> preferred = allSubs.stream()
                .filter(s -> !"CANCELLED".equalsIgnoreCase(s.getStatus()) && !"EXPIRED".equalsIgnoreCase(s.getStatus()))
                .filter(s -> "ACTIVE".equalsIgnoreCase(s.getStatus()) || "FROZEN".equalsIgnoreCase(s.getStatus()))
                .findFirst();
        if (preferred.isPresent()) {
            return preferred.get();
        }
        Subscription latest = allSubs.get(0);
        if ("CANCELLED".equalsIgnoreCase(latest.getStatus()) || "EXPIRED".equalsIgnoreCase(latest.getStatus())) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_subscription_found");
        }
        return latest;
    }

    @Transactional
    public az.fitnest.order.dto.AdminUserSubscriptionResponse freezeUserSubscription(Long userId, int days) {
        log.info("Admin freeze requested for userId={}, days={}", userId, days);
        List<Subscription> activeSubs = subscriptionRepository.findByUserIdAndStatus(userId, "ACTIVE");
        if (activeSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription sub = activeSubs.get(0);
        var eligibility = subscriptionFreezeService.getEligibility(userId, sub.getSubscriptionId());
        if (!eligibility.eligible()) {
            throw new az.fitnest.order.exception.BadRequestException(eligibility.reason());
        }
        if (days < 1 || days > eligibility.totalDays()) {
            throw new az.fitnest.order.exception.BadRequestException("error.freeze.invalid_days");
        }
        if (days > eligibility.availableDays()) {
            throw new az.fitnest.order.exception.ConflictException("error.freeze.limit_exceeded");
        }
        var preview = subscriptionFreezeService.previewFreeze(userId, sub.getSubscriptionId(), days);
        String idempotencyKey = "admin-freeze-" + userId + "-" + sub.getSubscriptionId() + "-" + days + "-"
                + java.util.UUID.randomUUID();
        subscriptionFreezeService.commitFreeze(
                userId,
                sub.getSubscriptionId(),
                new az.fitnest.order.dto.freeze.FreezeCommitRequest(preview.previewId()),
                idempotencyKey);
        log.info("Admin freeze committed for userId={}, subscriptionId={}, days={}", userId, sub.getSubscriptionId(), days);
        return getUserSubscriptionDetail(userId);
    }

    @Transactional
    public az.fitnest.order.dto.AdminUserSubscriptionResponse unfreezeUserSubscription(Long userId) {
        log.info("Admin unfreeze requested for userId={}", userId);
        unfreezeSubscription(userId);
        return getUserSubscriptionDetail(userId);
    }

    @Transactional
    public az.fitnest.order.dto.AdminUserSubscriptionResponse updateEntryLimit(
            Long userId, az.fitnest.order.dto.UpdateEntryLimitRequest request) {
        log.info("Admin updating entry limit for userId={}, remainingLimit={}, totalLimit={}",
                userId, request.remainingLimit(), request.totalLimit());

        Subscription sub = resolveCurrentSubscriptionForAdmin(userId);

        int newRemaining = request.remainingLimit();

        Integer newTotal;
        if (request.totalLimit() != null) {
            newTotal = Math.max(request.totalLimit(), newRemaining);
        } else {
            // Added visits also raise the total: QR entry and the app compare visits made with the total.
            int currentTotal = sub.getTotalLimit() != null ? sub.getTotalLimit() : 0;
            long visitsMade = gymVisitRepository.countUsedByPlan(
                    sub.getSubscriptionId(), sub.getEntryMode() == az.fitnest.order.model.enums.EntryMode.STANDARD);
            newTotal = Math.max(currentTotal, (int) visitsMade + newRemaining);
        }

        sub.setRemainingLimit(newRemaining);
        sub.setTotalLimit(newTotal);

        boolean expired = sub.getEndAt() != null && sub.getEndAt().isBefore(LocalDateTime.now());
        boolean hasFrozen = sub.getFrozenSessions() != null && sub.getFrozenSessions() > 0;
        if (newRemaining <= 0 && !hasFrozen) {
            if ("ACTIVE".equals(sub.getStatus())) {
                sub.setStatus("FINISHED");
            }
        } else if (newRemaining > 0 && !expired && "FINISHED".equals(sub.getStatus())) {
            sub.setStatus("ACTIVE");
        }

        subscriptionRepository.save(sub);
        subscriptionEventPublisher.publishSubscriptionEvent(userId, "LIMIT_UPDATED", sub.getSubscriptionId());
        log.info("Admin updated entry limit for userId={}, subscriptionId={}, remaining={}, total={}, status={}",
                userId, sub.getSubscriptionId(), newRemaining, newTotal, sub.getStatus());

        return getUserSubscriptionDetail(userId);
    }

    @Transactional
    public void freezeSession(Long userId) {
        List<Subscription> activeSubs = subscriptionRepository.findByUserIdAndStatus(userId, "ACTIVE");
        if (activeSubs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription subscription = activeSubs.stream()
                .max((a, b) -> a.getEndAt().compareTo(b.getEndAt()))
                .get();

        if (subscription.getRemainingLimit() == null || subscription.getRemainingLimit() <= 0) {
            throw new az.fitnest.order.exception.BadRequestException("error.no_remaining_visits");
        }

        subscription.setRemainingLimit(subscription.getRemainingLimit() - 1);
        if (subscription.getFrozenSessions() == null) {
            subscription.setFrozenSessions(0);
        }
        subscription.setFrozenSessions(subscription.getFrozenSessions() + 1);

        if (subscription.getRemainingLimit() == 0) {
            subscription.setStatus("FINISHED");
        }

        subscriptionRepository.save(subscription);
        log.info("Froze 1 session for user {}. Remaining: {}, Frozen: {}", userId, subscription.getRemainingLimit(),
                subscription.getFrozenSessions());
    }

    @Transactional
    public void restoreSession(Long userId) {
        List<Subscription> subs = subscriptionRepository.findByUserIdAndStatusIn(userId, List.of("ACTIVE", "FINISHED"));
        if (subs.isEmpty()) {
            return;
        }
        Subscription subscription = subs.stream()
                .max((a, b) -> a.getEndAt().compareTo(b.getEndAt()))
                .get();

        if (subscription.getFrozenSessions() == null || subscription.getFrozenSessions() <= 0) {
            log.warn("Attempted to restore session for user {} but no sessions are frozen.", userId);
            return;
        }

        subscription.setFrozenSessions(subscription.getFrozenSessions() - 1);
        if (subscription.getRemainingLimit() == null) {
            subscription.setRemainingLimit(0);
        }
        subscription.setRemainingLimit(subscription.getRemainingLimit() + 1);

        if ("FINISHED".equals(subscription.getStatus()) && subscription.getRemainingLimit() > 0) {
            subscription.setStatus("ACTIVE");
        }

        subscriptionRepository.save(subscription);
        log.info("Restored 1 session for user {}. Remaining: {}, Frozen: {}", userId, subscription.getRemainingLimit(),
                subscription.getFrozenSessions());
    }

    @Transactional
    public void consumeFrozenSession(Long userId) {
        List<Subscription> subs = subscriptionRepository.findByUserIdAndStatusIn(userId, List.of("ACTIVE", "FINISHED"));
        if (subs.isEmpty()) {
            throw new az.fitnest.order.exception.ResourceNotFoundException("error.no_active_subscription");
        }
        Subscription subscription = subs.stream()
                .max((a, b) -> {
                    if (a.getEndAt() != null && b.getEndAt() != null) {
                        return a.getEndAt().compareTo(b.getEndAt());
                    } else if (a.getEndAt() != null) {
                        return 1;
                    } else if (b.getEndAt() != null) {
                        return -1;
                    } else if (a.getStartAt() != null && b.getStartAt() != null) {
                        return a.getStartAt().compareTo(b.getStartAt());
                    } else {
                        return 0;
                    }
                })
                .get();

        if (subscription.getFrozenSessions() == null || subscription.getFrozenSessions() <= 0) {
            log.warn("Attempted to consume frozen session for user {} but none are frozen.", userId);
            return;
        }

        subscription.setFrozenSessions(subscription.getFrozenSessions() - 1);
        subscriptionRepository.save(subscription);
        log.info("Consumed/Deleted 1 frozen session for user {}. Remaining frozen: {}", userId,
                subscription.getFrozenSessions());
    }

    /**
     * Effective end of a subscription. For a FROZEN subscription this is the freeze-extended end
     * (the date the plan will actually end once the freeze completes), not the raw end_at.
     */
    private LocalDateTime effectiveSubscriptionEnd(Subscription sub) {
        if (sub == null) {
            return null;
        }
        if ("FROZEN".equalsIgnoreCase(String.valueOf(sub.getStatus()).trim())) {
            Optional<az.fitnest.order.model.entity.SubscriptionFreeze> activeFreeze =
                    subscriptionFreezeRepository.findBySubscriptionIdAndStatus(
                            sub.getSubscriptionId(), az.fitnest.order.model.enums.FreezeStatus.ACTIVE);
            if (activeFreeze.isPresent()) {
                az.fitnest.order.model.entity.SubscriptionFreeze freeze = activeFreeze.get();
                if (freeze.getExpiryBefore() != null && freeze.getRequestedDays() > 0) {
                    return freeze.getExpiryBefore().plusDays(freeze.getRequestedDays());
                }
                if (freeze.getExpiryAfter() != null) {
                    return freeze.getExpiryAfter();
                }
                if (freeze.getPlanEndAt() != null && freeze.getExpiryBefore() != null) {
                    long days = java.time.temporal.ChronoUnit.DAYS.between(
                            freeze.getStartAt().toLocalDate(), freeze.getPlanEndAt().toLocalDate());
                    if (days > 0) {
                        return freeze.getExpiryBefore().plusDays(days);
                    }
                }
            }
        }
        return sub.getEndAt();
    }

    private void checkLazyFinalize(Subscription subscription) {
        if (subscription != null && "FROZEN".equalsIgnoreCase(subscription.getStatus()) && subscriptionFreezeRepository != null) {
            var activeFreezeOpt = subscriptionFreezeRepository.findBySubscriptionIdAndStatus(subscription.getSubscriptionId(), az.fitnest.order.model.enums.FreezeStatus.ACTIVE);
            if (activeFreezeOpt != null) {
                activeFreezeOpt.ifPresent(activeFreeze -> {
                    if (activeFreeze.getPlanEndAt() != null && !activeFreeze.getPlanEndAt().isAfter(LocalDateTime.now())) {
                        log.info("Lazy-completing expired freeze id={} for subscriptionId={}", activeFreeze.getId(), subscription.getSubscriptionId());
                        freezeFinalizeService.complete(activeFreeze);
                        subscriptionRepository.findById(subscription.getSubscriptionId()).ifPresent(updated -> {
                            subscription.setStatus(updated.getStatus());
                            subscription.setEndAt(updated.getEndAt());
                            subscription.setFrozenAt(updated.getFrozenAt());
                            subscription.setUnfreezesAt(updated.getUnfreezesAt());
                        });
                    }
                });
            }
        }
    }
}
