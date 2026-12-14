package az.fitnest.order.service.homegym;

import az.fitnest.order.config.HomeGymLimits;
import az.fitnest.order.client.CatalogServiceGrpcClient;
import az.fitnest.order.event.SubscriptionEvent;
import az.fitnest.order.model.entity.HomeGymConfirmationToken;
import az.fitnest.order.model.enums.ConfirmationType;
import az.fitnest.order.model.enums.HomeGymEndReason;
import az.fitnest.order.model.enums.HomeGymStatus;
import az.fitnest.order.repository.HomeGymConfirmationTokenRepository;
import az.fitnest.order.dto.homegym.HomeGymCheckInContext;
import az.fitnest.order.dto.homegym.HomeGymCheckInResult;
import az.fitnest.order.event.SubscriptionEventPublisher;
import az.fitnest.order.model.entity.GymVisit;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.model.entity.SubscriptionHomeGym;
import az.fitnest.order.model.enums.CheckInDecision;
import az.fitnest.order.model.enums.EntryMode;
import az.fitnest.order.model.enums.VisitEntryType;
import az.fitnest.order.model.enums.VisitRejectCode;
import az.fitnest.order.repository.GymVisitRepository;
import az.fitnest.order.repository.SubscriptionHomeGymRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import az.fitnest.order.service.visithistory.VisitAttemptRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * QR check-in decision engine (spec R3, R5-R8, R11, R14-R18).
 *
 * <p>Catalog resolves the time-slot rule and price snapshot before calling order. This
 * service performs the stateful part: home-gym vs standard entry, the R5 other-gym
 * allowance and counter maintenance.
 */
@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class HomeGymCheckInService {

    public static final String CONFIRMATION_SWITCH_TO_STANDARD = "SWITCH_TO_STANDARD";
    private static final int CONFIRMATION_TTL_MINUTES = 5;
    /** The app offers "change" for 7 seconds; the rest covers picking the zone and the network. */
    static final int CATEGORY_CHANGE_SECONDS = 30;

    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionHomeGymRepository homeGymRepository;
    private final GymVisitRepository gymVisitRepository;
    private final HomeGymPeriodCalculator periodCalculator;
    private final SubscriptionEventPublisher eventPublisher;
    private final HomeGymLimits homeGymLimits;
    private final VisitAttemptRecorder attemptRecorder;
    private final HomeGymConfirmationTokenRepository confirmationTokenRepository;
    private final CatalogServiceGrpcClient catalogClient;

    @Transactional
    public HomeGymCheckInResult checkIn(HomeGymCheckInContext context) {
        Long userId = context.userId();
        Long gymId = context.gymId();
        LocalDateTime now = periodCalculator.now();
        LocalDateTime dayStart = periodCalculator.dayStart(now);
        LocalDateTime dayEnd = periodCalculator.nextDayStart(now);
        // One snapshot per request: the daily/monthly/lock gates must not mix two configurations.
        HomeGymLimits.Snapshot config = homeGymLimits.snapshot();

        // T-16: the mobile app generates a UUID v4 for every QR read and reuses it on
        // retries. Anything else is a client bug and must not reach the dedup index.
        if (context.qrScanId() != null && !isCanonicalUuid(context.qrScanId())) {
            return rejected(CheckInDecision.INVALID_QR_SCAN_ID, config);
        }

        Subscription locked = lockCurrentSubscription(userId);
        if (locked == null) {
            recordReject(null, gymId, context, VisitRejectCode.SUBSCRIPTION_EXPIRED, now);
            return rejected(CheckInDecision.NO_ACTIVE_SUBSCRIPTION, config);
        }
        if ("FROZEN".equals(locked.getStatus())) {
            recordReject(locked, gymId, context, VisitRejectCode.SUBSCRIPTION_FROZEN, now);
            return rejected(CheckInDecision.SUBSCRIPTION_FROZEN, config);
        }
        if (locked.getEndAt() != null && locked.getEndAt().isBefore(now)) {
            recordReject(locked, gymId, context, VisitRejectCode.SUBSCRIPTION_EXPIRED, now);
            return rejected(CheckInDecision.NO_ACTIVE_SUBSCRIPTION, config);
        }

        Subscription subscription = locked;
        LocalDate periodStart = periodCalculator.periodStart(subscription.getStartAt(), now.toLocalDate());
        int limit = config.effectiveMonthlyLimit(subscription.getTotalLimit());

        SubscriptionHomeGym active = homeGymRepository.findActiveForUpdate(subscription.getSubscriptionId())
                .orElse(null);
        EntryMode mode = subscription.getEntryMode() != null
                ? subscription.getEntryMode() : EntryMode.HOME_GYM_PENDING;
        if (active != null && mode != EntryMode.HOME_GYM) {
            // Repair a partially applied transition (e.g. crash between row and mode writes).
            mode = EntryMode.HOME_GYM;
            subscription.setEntryMode(mode);
        }

        long homeVisits = active == null ? 0
                : gymVisitRepository.countCountableBySubscriptionAndPeriodAndTypeAndGym(
                        subscription.getSubscriptionId(), periodStart, VisitEntryType.HOME_UNLIMITED, active.getGymId());
        long standardVisits = gymVisitRepository.countCountableBySubscriptionAndPeriodAndType(
                subscription.getSubscriptionId(), periodStart, VisitEntryType.STANDARD);
        // Once the subscription is in STANDARD mode every HOME_UNLIMITED visit of the month
        // counts against the limit too (R5). The same total is used for the limit check even
        // in HOME_GYM mode so home visits made before an R13/R11 home-gym change are not lost.
        long allHomeVisits = gymVisitRepository.countCountableBySubscriptionAndPeriodAndType(
                subscription.getSubscriptionId(), periodStart, VisitEntryType.HOME_UNLIMITED);
        long totalVisits = standardVisits + allHomeVisits;
        boolean generalFirst = homeGymLimits.generalLimitFirst();
        // With a home gym the general allowance is monthly (12), even if the plan holds more.
        int generalLimit = Math.min(limit, config.standardMonthlyLimit());
        long standardVisitsUsed = generalFirst
                ? Math.min(totalVisits, active != null ? generalLimit : limit)
                : standardVisits + (mode == EntryMode.STANDARD ? allHomeVisits : 0);

        // T-16: a retried QR scan with the same client-generated id must not write a second
        // visit. The subscription row is already locked, so the check is race-free.
        if (context.qrScanId() != null) {
            GymVisit duplicate = gymVisitRepository
                    .findFirstBySubscriptionIdAndQrScanIdOrderByCheckedInAtDesc(
                            subscription.getSubscriptionId(), context.qrScanId())
                    .orElse(null);
            if (duplicate != null) {
                // T-16: an id may only be replayed for the gym and category it was first used at.
                if (!duplicate.getGymId().equals(gymId)
                        || !Objects.equals(duplicate.getCategoryId(), context.categoryId())) {
                    return rejected(CheckInDecision.QR_SCAN_CONFLICT, config);
                }
                VisitEntryType duplicateType = duplicate.getEntryType() != null
                        ? duplicate.getEntryType() : VisitEntryType.STANDARD;
                CheckInDecision duplicateDecision = duplicateType == VisitEntryType.HOME_UNLIMITED
                        ? CheckInDecision.ENTERED_HOME_UNLIMITED : CheckInDecision.ENTERED_STANDARD;
                return entered(duplicateDecision, duplicateType, duplicate, duplicate.getHomeGymId(),
                        standardVisitsUsed, limit, homeVisits, mode);
            }
        }

        // SCRUM-237: the home-gym bonus covers only the gym's main category.
        boolean homeSubcategory = active != null && active.getGymId().equals(gymId) && context.subcategory();
        boolean atHomeGym = active != null && active.getGymId().equals(gymId) && !homeSubcategory;

        // R10: reservations (consumeFrozen) keep their legacy behaviour and never consume
        // the monthly limit, but the home-gym decision still applies for entry type.
        if (context.consumeFrozen()) {
            // Preserve the legacy reservation contract: a frozen session must exist.
            if (subscription.getFrozenSessions() == null || subscription.getFrozenSessions() <= 0) {
                throw new az.fitnest.order.exception.BadRequestException("error.no_frozen_sessions_available");
            }
            if (atHomeGym) {
                GymVisit visit = recordVisit(subscription, gymId, active.getGymId(), periodStart, now,
                        VisitEntryType.HOME_UNLIMITED, context, false);
                consumeFrozenSession(subscription);
                publishCheckIn(subscription, true);
                return entered(CheckInDecision.ENTERED_HOME_UNLIMITED, VisitEntryType.HOME_UNLIMITED, visit,
                        active.getGymId(), standardVisitsUsed, limit, homeVisits, mode);
            }
            if (active == null && mode == EntryMode.HOME_GYM_PENDING) {
                GymVisit visit = recordVisit(subscription, gymId, null, periodStart, now,
                        VisitEntryType.STANDARD, context, false);
                consumeFrozenSession(subscription);
                publishCheckIn(subscription, true);
                return entered(CheckInDecision.ENTERED_OFFER_HOME_GYM, VisitEntryType.STANDARD, visit,
                        null, standardVisitsUsed, limit, homeVisits, mode);
            }
            GymVisit visit = recordVisit(subscription, gymId, active != null ? active.getGymId() : null,
                    periodStart, now, VisitEntryType.STANDARD, context, false);
            consumeFrozenSession(subscription);
            publishCheckIn(subscription, true);
            return entered(CheckInDecision.ENTERED_STANDARD, VisitEntryType.STANDARD, visit,
                    active != null ? active.getGymId() : null, standardVisitsUsed, limit, homeVisits, mode);
        }

        // 1. Entering the active home gym: R21 daily and monthly gates, then unlimited entry (R3).
        if (atHomeGym) {
            long homeVisitsToday = gymVisitRepository.countCountableBySubscriptionAndGymAndTypeBetween(
                    subscription.getSubscriptionId(), gymId, VisitEntryType.HOME_UNLIMITED, dayStart, dayEnd);
            if (homeVisitsToday >= config.homeGymDailyLimit()) {
                recordReject(subscription, active.getGymId(), context, VisitRejectCode.DAILY_LIMIT_REACHED, now);
                return dailyLimitReached(subscription, active, homeVisits, standardVisitsUsed, limit,
                        periodStart, now);
            }
            if (homeVisits >= config.homeGymMonthlyLimit()) {
                recordReject(subscription, active.getGymId(), context, VisitRejectCode.HOME_MONTHLY_LIMIT_REACHED, now);
                return monthlyLimitReached(subscription, active, homeVisits, standardVisitsUsed, limit,
                        periodStart);
            }
            GymVisit visit = recordVisit(subscription, gymId, active.getGymId(), periodStart, now,
                    VisitEntryType.HOME_UNLIMITED, context, true);
            // The first visits of the month use up the general allowance; later home visits are free.
            if (generalFirst && totalVisits < generalLimit) {
                decrementRemainingLimit(subscription, false);
                subscriptionRepository.save(subscription);
            }
            publishCheckIn(subscription, false);
            return entered(CheckInDecision.ENTERED_HOME_UNLIMITED, VisitEntryType.HOME_UNLIMITED, visit,
                    active.getGymId(), generalFirst ? Math.min(totalVisits + 1, generalLimit) : standardVisitsUsed,
                    generalFirst ? generalLimit : limit, homeVisits + 1, mode);
        }

        // SCRUM-237: a subcategory of the home gym is a standard entry and, once confirmed, drops the home gym.
        if (homeSubcategory) {
            if (totalVisits >= generalLimit || homeVisits >= config.otherGymsLockThreshold()) {
                recordReject(subscription, gymId, context, VisitRejectCode.STANDARD_LIMIT_REACHED, now);
                return limitExceeded(subscription, gymId, active, generalLimit, standardVisitsUsed, homeVisits,
                        periodStart, now);
            }
            return switchToStandard(context, subscription, active, homeVisits, standardVisitsUsed,
                    totalVisits, limit, periodStart, now, config);
        }

        // 2. Another gym with an active home gym: R5/R6.
        // The home gym stays active. Another gym is a normal standard entry that consumes
        // the monthly general allowance; only once that allowance is used up (or the home
        // gym already reached the other-gyms lock threshold) does the QR get rejected.
        if (active != null) {
            if (homeVisits >= config.otherGymsLockThreshold()) {
                recordReject(subscription, gymId, context, VisitRejectCode.OTHER_GYMS_LOCKED, now);
                return otherGymsLocked(subscription, gymId, active, homeVisits, standardVisitsUsed, limit, periodStart);
            }
            if (totalVisits >= generalLimit) {
                recordReject(subscription, gymId, context, VisitRejectCode.STANDARD_LIMIT_REACHED, now);
                return limitExceeded(subscription, gymId, active, generalLimit, standardVisitsUsed, homeVisits,
                        periodStart, now);
            }
            // Spec v4 / R5: going elsewhere needs a confirmation and drops the home gym.
            if (generalFirst) {
                return switchToStandard(context, subscription, active, homeVisits, standardVisitsUsed,
                        totalVisits, limit, periodStart, now, config);
            }

            GymVisit visit = recordVisit(subscription, gymId, active.getGymId(), periodStart, now,
                    VisitEntryType.STANDARD, context, true);
            decrementRemainingLimit(subscription, false);
            subscriptionRepository.save(subscription);
            publishCheckIn(subscription, false);

            return entered(CheckInDecision.ENTERED_STANDARD, VisitEntryType.STANDARD, visit,
                    active.getGymId(), standardVisitsUsed + 1, generalLimit, homeVisits, mode);
        }

        // 3. Standard mode / no home gym yet.
        if (totalVisits >= limit) {
            recordReject(subscription, gymId, context, VisitRejectCode.STANDARD_LIMIT_REACHED, now);
            return limitExceeded(subscription, gymId, null, limit, standardVisitsUsed, homeVisits, periodStart, now);
        }

        GymVisit visit = recordVisit(subscription, gymId, null, periodStart, now,
                VisitEntryType.STANDARD, context, true);
        decrementRemainingLimit(subscription, mode == EntryMode.STANDARD);
        subscriptionRepository.save(subscription);
        publishCheckIn(subscription, false);

        boolean offer = mode == EntryMode.HOME_GYM_PENDING
                && totalVisits == 0
                && !homeGymRepository.existsBySubscriptionId(subscription.getSubscriptionId());

        return entered(offer ? CheckInDecision.ENTERED_OFFER_HOME_GYM : CheckInDecision.ENTERED_STANDARD,
                VisitEntryType.STANDARD, visit, null, standardVisitsUsed + 1, limit, homeVisits, mode);
    }

    /**
     * Corrects the zone of an entry that was just made, once. Only the category and its price change: the
     * entry stays one STANDARD visit. Home-gym entries are excluded because they would also move the bonus.
     *
     * @return null when changed, otherwise the refusal code
     */
    @Transactional
    public String changeCategory(Long userId, Long gymId, Long visitId, Long categoryId, boolean subcategory,
                                 BigDecimal singlePrice, BigDecimal unlimitedPrice) {
        // Same lock as check-in, so two taps cannot both pass the "once" check.
        Subscription subscription = lockCurrentSubscription(userId);
        GymVisit visit = gymVisitRepository.findById(visitId).orElse(null);
        if (subscription == null || visit == null || !visit.getUserId().equals(userId)
                || !visit.getGymId().equals(gymId)
                || !visit.getSubscriptionId().equals(subscription.getSubscriptionId())) {
            return "ENTRY_NOT_FOUND";
        }
        LocalDateTime now = periodCalculator.now();
        if (visit.getCheckedInAt().plusSeconds(CATEGORY_CHANGE_SECONDS).isBefore(now)) {
            return "CORRECTION_WINDOW_EXPIRED";
        }
        if (visit.getCategoryChangedAt() != null) {
            return "CORRECTION_ALREADY_USED";
        }
        boolean homeGymHere = homeGymRepository.findActiveForUpdate(subscription.getSubscriptionId())
                .map(active -> active.getGymId().equals(gymId)).orElse(false);
        if (visit.getEntryType() != VisitEntryType.STANDARD || gymId.equals(visit.getHomeGymId()) || homeGymHere) {
            return "CORRECTION_NOT_ALLOWED";
        }
        visit.setCategoryId(categoryId);
        visit.setSubcategory(subcategory);
        visit.setSinglePrice(singlePrice);
        visit.setUnlimitedPrice(unlimitedPrice);
        visit.setCategoryChangedAt(now);
        gymVisitRepository.save(visit);
        return null;
    }

    // ------------------------------------------------------------------
    // Decisions
    // ------------------------------------------------------------------

    private HomeGymCheckInResult entered(CheckInDecision decision, VisitEntryType entryType, GymVisit visit,
                                          Long homeGymId, long standardVisits, int limit, long homeVisits,
                                          EntryMode mode) {
        return new HomeGymCheckInResult(
                true,
                decision,
                messageKey(decision),
                entryType,
                visit.getId(),
                homeGymId,
                null,
                standardVisits,
                // The success screen is monthly (12) even if the plan holds more; enforcement keeps the plan limit.
                Math.min(limit, homeGymLimits.snapshot().standardMonthlyLimit()),
                homeVisits,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    /** Rejections carry no visit; the message key is the one {@link #messageKey} defines. */
    private HomeGymCheckInResult rejected(CheckInDecision decision, HomeGymLimits.Snapshot config) {
        return new HomeGymCheckInResult(false, decision, messageKey(decision), null, null, null, null,
                0, config.standardMonthlyLimit(), 0, null, null, null, null, null, null, null);
    }

    private HomeGymCheckInResult otherGymsLocked(Subscription subscription, Long gymId,
                                                 SubscriptionHomeGym active, long homeVisits,
                                                 long standardVisits, int limit, LocalDate periodStart) {
        return new HomeGymCheckInResult(
                false,
                CheckInDecision.OTHER_GYMS_LOCKED,
                "home_gym.other_gyms_locked",
                null,
                null,
                active.getGymId(),
                gymId,
                standardVisits,
                limit,
                homeVisits,
                periodCalculator.toOffset(periodCalculator.periodEndsAt(subscription.getStartAt())),
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private HomeGymCheckInResult limitExceeded(Subscription subscription, Long gymId,
                                               SubscriptionHomeGym active, int limit, long standardVisits,
                                               long homeVisits, LocalDate periodStart, LocalDateTime now) {
        return new HomeGymCheckInResult(
                false,
                CheckInDecision.VISIT_LIMIT_EXCEEDED,
                "qr.limit_reached",
                null,
                null,
                active != null ? active.getGymId() : null,
                gymId,
                standardVisits,
                limit,
                homeVisits,
                null,
                periodCalculator.toOffset(periodCalculator.periodEndsAt(subscription.getStartAt())),
                null,
                null,
                null,
                null,
                null);
    }

    private HomeGymCheckInResult switchToStandard(HomeGymCheckInContext context, Subscription subscription,
                                                  SubscriptionHomeGym active, long homeVisits,
                                                  long standardVisits, long totalVisits, int limit,
                                                  LocalDate periodStart, LocalDateTime now,
                                                  HomeGymLimits.Snapshot config) {
        Long gymId = context.gymId();
        HomeGymConfirmationToken token = CONFIRMATION_SWITCH_TO_STANDARD.equalsIgnoreCase(context.confirmation())
                ? validateConfirmationToken(context, subscription, active, homeVisits, now, config)
                : null;
        if (token == null) {
            // The allowance that applies here is monthly (12), even if the plan holds more.
            return confirmationRequired(subscription, gymId, active, homeVisits, standardVisits,
                    Math.min(limit, config.standardMonthlyLimit()), now);
        }
        token.setUsedAt(now);
        confirmationTokenRepository.save(token);

        // R5: HOME_GYM -> STANDARD and the visit are written in the same transaction.
        GymVisit visit = recordVisit(subscription, gymId, active.getGymId(), periodStart, now,
                VisitEntryType.STANDARD, context, true);
        String homeGymName = safeGymName(active.getGymId(), subscription.getPackageId());
        active.setStatus(HomeGymStatus.REMOVED_BY_SWITCH);
        active.setEndedAt(now);
        active.setEndReason(HomeGymEndReason.SWITCH);
        active.setEndReasonVisitId(visit.getId());
        homeGymRepository.save(active);

        subscription.setEntryMode(EntryMode.STANDARD);
        // In STANDARD mode this month's home visits count too; without "12 first" they were never deducted.
        if (!homeGymLimits.generalLimitFirst() && subscription.getRemainingLimit() != null) {
            subscription.setRemainingLimit((int) Math.max(0, subscription.getRemainingLimit() - homeVisits));
        }
        decrementRemainingLimit(subscription, false);
        subscriptionRepository.save(subscription);

        SubscriptionEvent event = new SubscriptionEvent(subscription.getUserId(),
                "HOME_GYM_REMOVED_BY_SWITCH", subscription.getSubscriptionId());
        event.setGymId(active.getGymId());
        event.setPreviousGymId(active.getGymId());
        event.setGymName(homeGymName);
        eventPublisher.publishSubscriptionEvent(subscription.getUserId(), event.getAction(),
                subscription.getSubscriptionId(), event);

        return entered(CheckInDecision.ENTERED_STANDARD, VisitEntryType.STANDARD, visit,
                null, totalVisits + 1, limit, homeVisits, EntryMode.STANDARD);
    }

    private HomeGymCheckInResult confirmationRequired(Subscription subscription, Long gymId,
                                                      SubscriptionHomeGym active, long homeVisits,
                                                      long standardVisits, int limit, LocalDateTime now) {
        HomeGymConfirmationToken token = createToken(subscription, gymId, now);
        String homeGymName = safeGymName(active.getGymId(), subscription.getPackageId());
        CheckInDecision decision = active.getGymId().equals(gymId)
                ? CheckInDecision.HOME_GYM_CONFIRMATION_REQUIRED : CheckInDecision.CONFIRMATION_REQUIRED;
        return new HomeGymCheckInResult(
                false,
                decision,
                messageKey(decision),
                null,
                null,
                active.getGymId(),
                gymId,
                standardVisits,
                limit,
                homeVisits,
                null,
                null,
                ConfirmationType.SWITCH_TO_STANDARD.name(),
                token.getToken(),
                periodCalculator.toOffset(token.getExpiresAt()),
                homeGymName,
                null);
    }

    /** R21: the home gym already had its one visit of the Baku calendar day. */
    private HomeGymCheckInResult dailyLimitReached(Subscription subscription, SubscriptionHomeGym active,
                                                   long homeVisits, long standardVisits, int limit,
                                                   LocalDate periodStart, LocalDateTime now) {
        return new HomeGymCheckInResult(
                false,
                CheckInDecision.DAILY_LIMIT_REACHED,
                "home_gym.daily_limit",
                null,
                null,
                active.getGymId(),
                active.getGymId(),
                standardVisits,
                limit,
                homeVisits,
                null,
                periodCalculator.toOffset(periodCalculator.periodEndsAt(
                        subscription.getStartAt(), periodStart)),
                null,
                null,
                null,
                null,
                periodCalculator.toOffset(periodCalculator.nextDayStart(now)));
    }

    /** R21: the home gym already had its 30 visits of the subscription month. */
    private HomeGymCheckInResult monthlyLimitReached(Subscription subscription, SubscriptionHomeGym active,
                                                     long homeVisits, long standardVisits, int limit,
                                                     LocalDate periodStart) {
        return new HomeGymCheckInResult(
                false,
                CheckInDecision.HOME_MONTHLY_LIMIT_REACHED,
                "home_gym.monthly_limit",
                null,
                null,
                active.getGymId(),
                active.getGymId(),
                standardVisits,
                limit,
                homeVisits,
                null,
                periodCalculator.toOffset(periodCalculator.periodEndsAt(
                        subscription.getStartAt(), periodStart)),
                null,
                null,
                null,
                null,
                null);
    }

    // ------------------------------------------------------------------
    // Token handling
    // ------------------------------------------------------------------

    private HomeGymConfirmationToken createToken(Subscription subscription, Long targetGymId, LocalDateTime now) {
        HomeGymConfirmationToken token = HomeGymConfirmationToken.builder()
                .token("c-" + UUID.randomUUID())
                .userId(subscription.getUserId())
                .subscriptionId(subscription.getSubscriptionId())
                .targetGymId(targetGymId)
                .confirmationType(ConfirmationType.SWITCH_TO_STANDARD)
                .createdAt(now)
                .expiresAt(now.plusMinutes(CONFIRMATION_TTL_MINUTES))
                .build();
        return confirmationTokenRepository.save(token);
    }

    /**
     * A token is valid only when the conditions it was issued for are unchanged:
     * same user/subscription/target gym, not expired, not used, and no home-gym visit
     * happened after the warning was shown (spec "Kənar hallar").
     */
    private HomeGymConfirmationToken validateConfirmationToken(HomeGymCheckInContext context,
                                                               Subscription subscription,
                                                               SubscriptionHomeGym active,
                                                               long homeVisits,
                                                               LocalDateTime now,
                                                               HomeGymLimits.Snapshot config) {
        String raw = context.confirmationToken();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Optional<HomeGymConfirmationToken> found = confirmationTokenRepository.findByTokenAndUsedAtIsNull(raw);
        if (found.isEmpty()) {
            return null;
        }
        HomeGymConfirmationToken token = found.get();
        boolean matches = token.getUserId().equals(subscription.getUserId())
                && token.getSubscriptionId().equals(subscription.getSubscriptionId())
                && token.getTargetGymId().equals(context.gymId())
                && token.getConfirmationType() == ConfirmationType.SWITCH_TO_STANDARD;
        boolean usable = matches && !token.getExpiresAt().isBefore(now)
                && homeVisits < config.otherGymsLockThreshold();
        if (usable) {
            Optional<GymVisit> latestHomeVisit = gymVisitRepository
                    .findFirstBySubscriptionIdAndGymIdAndEntryTypeOrderByCheckedInAtDesc(
                            subscription.getSubscriptionId(), active.getGymId(),
                            VisitEntryType.HOME_UNLIMITED);
            usable = latestHomeVisit.isEmpty()
                    || !latestHomeVisit.get().getCheckedInAt().isAfter(token.getCreatedAt());
        }
        if (!usable) {
            // Stale or invalid tokens are single-use as well: burn them and re-issue.
            token.setUsedAt(now);
            confirmationTokenRepository.save(token);
            return null;
        }
        return token;
    }

    // ------------------------------------------------------------------
    // Persistence helpers
    // ------------------------------------------------------------------

    /** Records a rejected QR attempt for the history; never affects the decision. */
    private void recordReject(Subscription subscription, Long gymId, HomeGymCheckInContext context,
                              VisitRejectCode rejectCode, LocalDateTime now) {
        attemptRecorder.record(subscription, context.userId(), gymId, context.gymName(), null,
                rejectCode, context.qrScanId(), now);
    }

    private GymVisit recordVisit(Subscription subscription, Long gymId, Long homeGymId, LocalDate periodStart,
                                 LocalDateTime now, VisitEntryType entryType, HomeGymCheckInContext context,
                                 boolean countsTowardsLimit) {
        GymVisit visit = GymVisit.builder()
                .userId(subscription.getUserId())
                .gymId(gymId)
                .gymName(context.gymName())
                .subscriptionId(subscription.getSubscriptionId())
                .checkedInAt(now)
                .entryType(entryType)
                .homeGymId(homeGymId)
                .periodStart(periodStart)
                .timeSlotRuleId(context.timeSlotRuleId())
                .pricePackage(context.pricePackage())
                .singlePrice(context.singlePrice())
                .unlimitedPrice(context.unlimitedPrice())
                .countsTowardsLimit(countsTowardsLimit)
                .qrScanId(context.qrScanId())
                .categoryId(context.categoryId())
                .subcategory(context.subcategory())
                .build();
        return gymVisitRepository.save(visit);
    }

    private void decrementRemainingLimit(Subscription subscription, boolean finishWhenEmpty) {
        if (subscription.getRemainingLimit() == null) {
            return;
        }
        int remaining = Math.max(0, subscription.getRemainingLimit() - 1);
        subscription.setRemainingLimit(remaining);
        if (finishWhenEmpty && remaining == 0
                && (subscription.getFrozenSessions() == null || subscription.getFrozenSessions() == 0)
                && !"FINISHED".equals(subscription.getStatus())) {
            subscription.setStatus("FINISHED");
        }
    }

    private void consumeFrozenSession(Subscription subscription) {
        if (subscription.getFrozenSessions() != null && subscription.getFrozenSessions() > 0) {
            subscription.setFrozenSessions(subscription.getFrozenSessions() - 1);
            subscriptionRepository.save(subscription);
            eventPublisher.publishSubscriptionEvent(subscription.getUserId(), "CHECKIN_FROZEN",
                    subscription.getSubscriptionId());
        }
    }

    private void publishCheckIn(Subscription subscription, boolean frozen) {
        if (frozen) {
            return;
        }
        // Prefer FINISHED when the visit exhausted the plan so admin stats invalidate via lifecycle action.
        String action = "FINISHED".equals(subscription.getStatus()) ? "FINISHED" : "CHECKIN";
        eventPublisher.publishSubscriptionEvent(subscription.getUserId(), action,
                subscription.getSubscriptionId());
    }

    private Subscription lockCurrentSubscription(Long userId) {
        List<Subscription> candidates = subscriptionRepository.findByUserIdAndStatusIn(userId,
                List.of("ACTIVE", "FINISHED"));
        if (candidates.isEmpty()) {
            return lockFirst(subscriptionRepository.findByUserIdAndStatus(userId, "FROZEN"));
        }
        Subscription current = candidates.stream()
                .max((a, b) -> compareByEndAt(a, b))
                .orElse(null);
        if (current == null) {
            return null;
        }
        return subscriptionRepository.findByIdForUpdate(current.getSubscriptionId()).orElse(current);
    }

    private Subscription lockFirst(List<Subscription> subscriptions) {
        if (subscriptions == null || subscriptions.isEmpty()) {
            return null;
        }
        Subscription current = subscriptions.get(0);
        return subscriptionRepository.findByIdForUpdate(current.getSubscriptionId()).orElse(current);
    }

    private int compareByEndAt(Subscription a, Subscription b) {
        if (a.getEndAt() != null && b.getEndAt() != null) {
            return a.getEndAt().compareTo(b.getEndAt());
        } else if (a.getEndAt() != null) {
            return 1;
        } else if (b.getEndAt() != null) {
            return -1;
        } else if (a.getStartAt() != null && b.getStartAt() != null) {
            return a.getStartAt().compareTo(b.getStartAt());
        }
        return 0;
    }

    private String safeGymName(Long gymId, Long packageId) {
        try {
            return catalogClient.getHomeGymInfo(gymId, packageId).name();
        } catch (Exception e) {
            log.debug("Could not resolve gym name for {}: {}", gymId, e.getMessage());
            return null;
        }
    }

    private String messageKey(CheckInDecision decision) {
        return switch (decision) {
            case ENTERED_HOME_UNLIMITED -> "home_gym.entered_home_unlimited";
            case ENTERED_STANDARD -> "home_gym.standard_mode.note";
            case ENTERED_OFFER_HOME_GYM -> "home_gym.first_qr_offer";
            case CONFIRMATION_REQUIRED -> "home_gym.switch_warning";
            case HOME_GYM_CONFIRMATION_REQUIRED -> "home_gym.subcategory_warning";
            case OTHER_GYMS_LOCKED -> "home_gym.other_gyms_locked";
            case VISIT_LIMIT_EXCEEDED -> "qr.limit_reached";
            case DAILY_LIMIT_REACHED -> "home_gym.daily_limit";
            case HOME_MONTHLY_LIMIT_REACHED -> "home_gym.monthly_limit";
            case TIER_NOT_ALLOWED_AT_THIS_TIME -> "qr.tier_not_allowed";
            case SUBSCRIPTION_FROZEN -> "error.subscription_frozen";
            case NO_ACTIVE_SUBSCRIPTION -> "home_gym.no_active_subscription";
            case QR_SCAN_CONFLICT -> "home_gym.qr_scan_conflict";
            case INVALID_QR_SCAN_ID -> "home_gym.invalid_qr_scan_id";
        };
    }

    /** T-16: canonical 36-character UUID (the mobile app sends a v4 UUID). */
    static boolean isCanonicalUuid(String value) {
        if (value == null || value.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
