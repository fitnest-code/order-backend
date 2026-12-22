package az.fitnest.order.model.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "orders")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Order {

    @Id
    @Column(name = "order_id")
    private String orderId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "type", nullable = false)
    private String type;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "amount", nullable = false)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false)
    private String currency;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Bank redirect / trx ref. ABB URLs with P_SIGN exceed 255 — must stay TEXT. */
    @Column(name = "provider_reference", columnDefinition = "TEXT")
    private String providerReference;

    @Column(name = "promo_campaign_id")
    private UUID promoCampaignId;

    @Column(name = "promo_code", length = 16)
    private String promoCode;

    @Column(name = "promo_discount_amount", precision = 10, scale = 2)
    private BigDecimal promoDiscountAmount;

    // Pricing campaign snapshot (V108, V130); separate from promo_* so refunds/reports can tell them apart.
    @Column(name = "pricing_campaign_id")
    private UUID pricingCampaignId;

    @Column(name = "pricing_campaign_code", length = 64)
    private String pricingCampaignCode;

    @Column(name = "pricing_discount_percent", precision = 5, scale = 2)
    private BigDecimal pricingDiscountPercent;

    @Column(name = "pricing_discount_amount", precision = 10, scale = 2)
    private BigDecimal pricingDiscountAmount;
}
