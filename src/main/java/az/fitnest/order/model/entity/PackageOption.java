package az.fitnest.order.model.entity;

import az.fitnest.order.landing.LandingChangeListener;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@EntityListeners(LandingChangeListener.class)
@Table(name = "membership_plan_options", indexes = {
    @Index(name = "idx_package_option_duration_months", columnList = "duration_months")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PackageOption extends BaseAuditableEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id")
    private SubscriptionPackage subscriptionPackage;

    @Column(name = "duration_months")
    private Integer durationMonths;

    @Column(name = "price_standard")
    private BigDecimal priceStandard;

    @Column(name = "price_discounted")
    private BigDecimal priceDiscounted;

    @Column(name = "campaign_price_discounted")
    private BigDecimal campaignPriceDiscounted;

    @Column(name = "discount_start_at")
    private OffsetDateTime discountStartAt;

    @Column(name = "discount_end_at")
    private OffsetDateTime discountEndAt;

    @Column(name = "is_active")
    private Boolean isActive;

    @Column(name = "entry_limit")
    private Integer entryLimit;
}
