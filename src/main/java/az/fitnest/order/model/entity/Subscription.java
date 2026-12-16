package az.fitnest.order.model.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import az.fitnest.order.model.enums.EntryMode;
import java.time.LocalDateTime;

@Entity
@Table(name = "subscriptions", indexes = {
    @Index(name = "idx_subscription_user_id", columnList = "user_id"),
    @Index(name = "idx_subscription_plan_id", columnList = "plan_id"),
    @Index(name = "idx_subscription_option_id", columnList = "option_id"),
    @Index(name = "idx_subscription_status", columnList = "status"),
    @Index(name = "idx_subscription_end_at", columnList = "end_at")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Subscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_id")
    private Long subscriptionId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "plan_id", nullable = false)
    private Long packageId;

    @Column(name = "option_id")
    private Long optionId;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "start_at", nullable = false)
    private LocalDateTime startAt;

    @Column(name = "end_at")
    private LocalDateTime endAt;

    @Column(name = "total_limit")
    private Integer totalLimit;

    @Column(name = "remaining_limit")
    private Integer remainingLimit;

    /**
     * Visits used in the whole plan, from the counter the admin panel shows and edits.
     * Null for old rows without that counter.
     */
    public Integer usedLimit() {
        return totalLimit == null || totalLimit <= 0 || remainingLimit == null
                ? null : Math.max(0, totalLimit - remainingLimit);
    }

    /**
     * @deprecated BRD v1.1: frozenAt is now tracked on SubscriptionFreeze.startAt.
     * Kept for backward sync with mobile until cutover. Do not write new business logic against this.
     */
    @Deprecated(since = "BRD-v1.1", forRemoval = false)
    @Column(name = "frozen_at")
    private LocalDateTime frozenAt;

    /**
     * @deprecated BRD v1.1: consumed days tracked on SubscriptionFreezeEntitlement.consumedDays.
     * Written for backward sync only.
     */
    @Deprecated(since = "BRD-v1.1", forRemoval = false)
    @Column(name = "frozen_days_used")
    private Integer frozenDaysUsed = 0;

    /**
     * @deprecated BRD v1.1: entitlement now sourced from SubscriptionFreezeEntitlement.totalDays.
     * Hardcoded to 0 in legacy code — do not use as source of truth.
     */
    @Deprecated(since = "BRD-v1.1", forRemoval = false)
    @Column(name = "allowed_freeze_days")
    private Integer allowedFreezeDays;

    /**
     * @deprecated BRD v1.1: unfreeze time tracked on SubscriptionFreeze.planEndAt.
     * Kept for backward sync with mobile until cutover.
     */
    @Deprecated(since = "BRD-v1.1", forRemoval = false)
    @Column(name = "unfreezes_at")
    private LocalDateTime unfreezesAt;

    @Column(name = "is_upgraded")
    private Boolean isUpgraded = false;

    @Column(name = "auto_payment_enabled")
    private Boolean autoPaymentEnabled = false;

    @Column(name = "frozen_sessions")
    private Integer frozenSessions = 0;

    @Column(name = "paid_duration_months")
    private Integer paidDurationMonths;

    @Column(name = "bonus_months", nullable = false)
    private Integer bonusMonths = 0;

    @Column(name = "campaign_id")
    private Long campaignId;

    @Column(name = "paid_until")
    private LocalDateTime paidUntil;

    @Column(name = "campaign_banner_dismissed_at")
    private LocalDateTime campaignBannerDismissedAt;

    /** Home-gym state machine (spec v2): HOME_GYM_PENDING -> HOME_GYM -> STANDARD. */
    @Enumerated(EnumType.STRING)
    @Column(name = "entry_mode", nullable = false, length = 30)
    private EntryMode entryMode = EntryMode.HOME_GYM_PENDING;

    /** Push "select your home gym" is sent once, 24h after purchase (spec push table). */
    @Column(name = "home_gym_reminder_sent_at")
    private LocalDateTime homeGymReminderSentAt;

    /**
     * Payment refund marker. A refund keeps {@code status = ACTIVE} until the paid period
     * runs out, so status alone cannot tell a refunded row apart from a live one
     * (V19). Post-purchase jobs, including the home-gym reminder, skip refunded rows.
     */
    @Column(name = "refunded_at")
    private LocalDateTime refundedAt;

    @Column(name = "purchase_payment_provider", length = 32)
    private String purchasePaymentProvider;

    @Column(name = "purchase_payment_order_id", length = 128)
    private String purchasePaymentOrderId;

    @Column(name = "purchase_bnpl_term")
    private Integer purchaseBnplTerm;

    /** Admin-selected display rail: BIRBANK_BOL_ODE or ABB_BNPL. */
    @Column(name = "payment_method", length = 32)
    private String paymentMethod;

    // Field access: Hibernate increments this directly — never mask null in a getter.
    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    @PostLoad
    void normalizeVersion() {
        if (version == null) {
            version = 0L;
        }
    }
}
