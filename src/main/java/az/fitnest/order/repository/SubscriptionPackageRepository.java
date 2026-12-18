package az.fitnest.order.repository;

import az.fitnest.order.model.entity.SubscriptionPackage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

@Repository
public interface SubscriptionPackageRepository extends JpaRepository<SubscriptionPackage, Long> {
    @Query(value = "SELECT p FROM SubscriptionPackage p LEFT JOIN FETCH p.options LEFT JOIN FETCH p.benefits", countQuery = "SELECT COUNT(p) FROM SubscriptionPackage p")
    org.springframework.data.domain.Page<SubscriptionPackage> findAllWithOptions(org.springframework.data.domain.Pageable pageable);

    @Query("SELECT p FROM SubscriptionPackage p LEFT JOIN FETCH p.options LEFT JOIN FETCH p.benefits")
    List<SubscriptionPackage> findAllWithOptions();
    @Query("""
    SELECT p FROM SubscriptionPackage p
    LEFT JOIN FETCH p.options o
    LEFT JOIN FETCH p.benefits
    WHERE p.id = :id
    """)
    java.util.Optional<SubscriptionPackage> findFullById(@Param("id") Long id);

    List<SubscriptionPackage> findByIsActiveTrue();

    @Query("SELECT p FROM SubscriptionPackage p LEFT JOIN FETCH p.options LEFT JOIN FETCH p.benefits WHERE p.isActive = true")
    List<SubscriptionPackage> findByIsActiveTrueWithOptions();

    @Query("SELECT p FROM SubscriptionPackage p LEFT JOIN FETCH p.options LEFT JOIN FETCH p.benefits WHERE p.id IN :ids")
    List<SubscriptionPackage> findAllByIdWithOptions(@Param("ids") List<Long> ids);

    /** Lowest tier first (recognised from the name in any language), unknown names last, then by id. */
    default List<SubscriptionPackage> findByIsActiveTrueOrdered() {
        return byTier(findByIsActiveTrue());
    }

    default List<SubscriptionPackage> findAllOrdered() {
        return byTier(findAll());
    }

    private static List<SubscriptionPackage> byTier(List<SubscriptionPackage> packages) {
        return packages.stream()
                .sorted(java.util.Comparator
                        .comparingInt((SubscriptionPackage p) -> {
                            int r = az.fitnest.order.util.SubscriptionTier.rankOf(p.getName());
                            return r == 0 ? Integer.MAX_VALUE : r;
                        })
                        .thenComparing(SubscriptionPackage::getId, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
    }

    @org.springframework.data.jpa.repository.Query("SELECT o FROM PackageOption o JOIN FETCH o.subscriptionPackage")
    List<az.fitnest.order.model.entity.PackageOption> findAllOptions();
}
