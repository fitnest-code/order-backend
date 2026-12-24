package az.fitnest.order.repository;

import az.fitnest.order.model.entity.Subscription;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SubscriptionRepository extends JpaRepository<Subscription, Long>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<Subscription> {
            @org.springframework.data.jpa.repository.Query("SELECT s FROM Subscription s WHERE s.status = 'FROZEN' AND s.unfreezesAt <= :now")
            java.util.List<Subscription> findExpiredFrozen(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT s.userId FROM Subscription s JOIN PackageOption o ON s.optionId = o.id WHERE o.durationMonths = :duration")
    java.util.List<Long> findUserIdsByDurationMonths(@org.springframework.data.repository.query.Param("duration") Integer duration);

            @org.springframework.data.jpa.repository.Query("SELECT s.userId FROM Subscription s")
            java.util.List<Long> findAllUserIds();
    List<Subscription> findByUserIdAndStatus(Long userId, String status);
    List<Subscription> findByUserId(Long userId);
    List<Subscription> findByUserIdAndStatusIn(Long userId, List<String> statuses);
    boolean existsByUserIdAndStatusIn(Long userId, List<String> statuses);
    List<Subscription> findByStatusInAndEndAtBefore(List<String> statuses, LocalDateTime now);
    List<Subscription> findByStatusIn(List<String> statuses);
    List<Subscription> findByStatusInAndEndAtBetween(List<String> statuses, LocalDateTime start, LocalDateTime end);
    List<Subscription> findByStatus(String status);
    List<Subscription> findByPackageId(Long packageId);
    List<Subscription> findByIsUpgraded(Boolean isUpgraded);
    List<Subscription> findByStatusAndAutoPaymentEnabledAndEndAtBetween(String status, Boolean autoPaymentEnabled, LocalDateTime start, LocalDateTime end);
    @org.springframework.data.jpa.repository.Query("SELECT s FROM Subscription s WHERE s.userId = :userId AND s.status = :status ORDER BY s.startAt DESC, s.subscriptionId DESC")
    List<Subscription> findByUserIdAndStatusOrderByStartAtDesc(Long userId, String status);
    @org.springframework.data.jpa.repository.Query("SELECT s FROM Subscription s WHERE s.userId = :userId ORDER BY s.startAt DESC, s.subscriptionId DESC")
    List<Subscription> findAllByUserIdOrderByStartAtDesc(Long userId);

    long countByStatusIn(List<String> statuses);
    long countByStatus(String status);
    long countByStatusInAndEndAtBetween(List<String> statuses, LocalDateTime start, LocalDateTime end);
    long countByIsUpgradedAndStartAtBetween(Boolean isUpgraded, LocalDateTime start, LocalDateTime end);
    long countByStartAtBetween(LocalDateTime start, LocalDateTime end);

    /** Dashboard: subscriptions with this status per plan. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT s.packageId, COUNT(s) FROM Subscription s " +
            "WHERE s.status = :status AND s.userId NOT IN :excluded GROUP BY s.packageId")
    List<Object[]> countByStatusPerPackage(
            @org.springframework.data.repository.query.Param("status") String status,
            @org.springframework.data.repository.query.Param("excluded") List<Long> excluded);

    /** Website: subscriptions in use (active or frozen, not refunded) per plan, as plan id and count. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT s.packageId, COUNT(s) FROM Subscription s " +
            "WHERE s.status IN ('ACTIVE', 'FROZEN') AND s.refundedAt IS NULL GROUP BY s.packageId")
    List<Object[]> countLivePerPackage();

    /** Dashboard: valid at this moment, or frozen; oldest first. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT s FROM Subscription s WHERE s.status = 'FROZEN' OR (s.status = 'ACTIVE' " +
            "AND s.startAt <= :now AND (s.endAt IS NULL OR s.endAt > :now)) ORDER BY s.startAt, s.subscriptionId")
    List<Subscription> findCurrentOrderByStartAt(@org.springframework.data.repository.query.Param("now") LocalDateTime now);

    @org.springframework.data.jpa.repository.Query(
            "SELECT s.packageId, COUNT(s) FROM Subscription s " +
            "WHERE s.startAt BETWEEN :start AND :end AND s.userId NOT IN :excluded GROUP BY s.packageId")
    List<Object[]> countStartedPerPackage(
            @org.springframework.data.repository.query.Param("start") LocalDateTime start,
            @org.springframework.data.repository.query.Param("end") LocalDateTime end,
            @org.springframework.data.repository.query.Param("excluded") List<Long> excluded);

    List<Subscription> findByUserIdIn(List<Long> userIds);

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT s.userId FROM Subscription s WHERE s.userId IN :userIds")
    java.util.Set<Long> findUserIdsWithSubscriptions(@org.springframework.data.repository.query.Param("userIds") java.util.Collection<Long> userIds);

    /** Dashboard sparkline: new subscription starts per day. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT CAST(s.startAt AS LocalDate), COUNT(s) FROM Subscription s " +
            "WHERE s.startAt BETWEEN :start AND :end AND s.userId NOT IN :excluded " +
            "GROUP BY CAST(s.startAt AS LocalDate) " +
            "ORDER BY CAST(s.startAt AS LocalDate)")
    List<Object[]> countStartsByDay(
            @org.springframework.data.repository.query.Param("start") LocalDateTime start,
            @org.springframework.data.repository.query.Param("end") LocalDateTime end,
            @org.springframework.data.repository.query.Param("excluded") List<Long> excluded);

    /** Dashboard: start and end of every non-cancelled subscription ending in the window, per user. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT s.userId, s.startAt, s.endAt FROM Subscription s " +
            "WHERE s.status IN ('ACTIVE', 'FROZEN', 'FINISHED', 'EXPIRED') " +
            "AND s.endAt BETWEEN :start AND :end AND s.userId NOT IN :excluded")
    List<Object[]> findEndingBetween(
            @org.springframework.data.repository.query.Param("start") LocalDateTime start,
            @org.springframework.data.repository.query.Param("end") LocalDateTime end,
            @org.springframework.data.repository.query.Param("excluded") List<Long> excluded);

    /** Dashboard: ended subscriptions per day of their end date. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT CAST(s.endAt AS LocalDate), COUNT(s) FROM Subscription s " +
            "WHERE s.status IN :statuses AND s.endAt BETWEEN :start AND :end AND s.userId NOT IN :excluded " +
            "GROUP BY CAST(s.endAt AS LocalDate)")
    List<Object[]> countEndsByDay(
            @org.springframework.data.repository.query.Param("statuses") List<String> statuses,
            @org.springframework.data.repository.query.Param("start") LocalDateTime start,
            @org.springframework.data.repository.query.Param("end") LocalDateTime end,
            @org.springframework.data.repository.query.Param("excluded") List<Long> excluded);

    /** Dashboard: purchases per day by users who already had an earlier subscription. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT CAST(s.startAt AS LocalDate), COUNT(s) FROM Subscription s " +
            "WHERE s.startAt BETWEEN :start AND :end AND s.userId NOT IN :excluded " +
            "AND EXISTS (SELECT 1 FROM Subscription p WHERE p.userId = s.userId AND p.startAt < s.startAt) " +
            "GROUP BY CAST(s.startAt AS LocalDate)")
    List<Object[]> countRenewalsByDay(
            @org.springframework.data.repository.query.Param("start") LocalDateTime start,
            @org.springframework.data.repository.query.Param("end") LocalDateTime end,
            @org.springframework.data.repository.query.Param("excluded") List<Long> excluded);

    @org.springframework.data.jpa.repository.Query(
            "SELECT s FROM Subscription s WHERE s.userId IN :userIds AND s.status IN :statuses " +
            "ORDER BY s.startAt DESC")
    List<Subscription> findByUserIdInAndStatusIn(
            @org.springframework.data.repository.query.Param("userIds") List<Long> userIds,
            @org.springframework.data.repository.query.Param("statuses") List<String> statuses);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT s FROM Subscription s WHERE s.subscriptionId = :id")
    Optional<Subscription> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") Long id);

    /**
     * Home-gym reminder candidates: active, still pending a selection, purchased at least
     * 24h ago and never reminded. Cancelled/expired/frozen rows are excluded because their
     * status is not ACTIVE; refunded rows are excluded by {@code refundedAt} because a
     * refund keeps the status ACTIVE (V19).
     */
    @org.springframework.data.jpa.repository.Query("SELECT s FROM Subscription s " +
            "WHERE s.status = 'ACTIVE' " +
            "AND s.entryMode = az.fitnest.order.model.enums.EntryMode.HOME_GYM_PENDING " +
            "AND s.startAt <= :cutoff " +
            "AND s.homeGymReminderSentAt IS NULL " +
            "AND s.refundedAt IS NULL " +
            "AND (s.endAt IS NULL OR s.endAt > :now)")
    List<Subscription> findHomeGymReminderCandidates(
            @org.springframework.data.repository.query.Param("cutoff") LocalDateTime cutoff,
            @org.springframework.data.repository.query.Param("now") LocalDateTime now);

    /** Ids only: the caller must lock the row fresh, not reuse a stale loaded entity. */
    @org.springframework.data.jpa.repository.Query("SELECT s.subscriptionId FROM Subscription s " +
            "WHERE s.purchasePaymentProvider = :provider AND s.purchasePaymentOrderId = :orderId")
    List<Long> findIdsByPurchasePayment(
            @org.springframework.data.repository.query.Param("provider") String provider,
            @org.springframework.data.repository.query.Param("orderId") String orderId);

    @org.springframework.data.jpa.repository.Query("SELECT s.subscriptionId FROM Subscription s " +
            "WHERE s.purchasePaymentOrderId = :orderId")
    List<Long> findIdsByPurchasePaymentOrderId(
            @org.springframework.data.repository.query.Param("orderId") String orderId);

    void deleteByUserId(Long userId);
}

