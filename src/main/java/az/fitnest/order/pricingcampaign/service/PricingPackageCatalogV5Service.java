package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.util.PriceResolver;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.pricingcampaign.dto.PackageOptionV5Dto;
import az.fitnest.order.pricingcampaign.dto.PackageV5Dto;
import az.fitnest.order.pricingcampaign.dto.PlanPricingDto;
import az.fitnest.order.pricingcampaign.dto.PricingDto;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

/** v5 catalog: campaign-aware plan pricing with explicit discount window fields for mobile. */
@Service
@RequiredArgsConstructor
public class PricingPackageCatalogV5Service {

    private final SubscriptionPackageRepository packageRepository;
    private final PricingCampaignService campaignService;

    @Transactional(readOnly = true)
    public List<PackageV5Dto> getPackages(Long userId) {
        PricingCampaign campaign = campaignService.applicableCampaign(userId).orElse(null);
        return packageRepository.findByIsActiveTrueOrdered().stream()
                .map(p -> toDto(p, campaign, userId))
                .toList();
    }

    private PackageV5Dto toDto(SubscriptionPackage p, PricingCampaign campaign, Long userId) {
        List<PackageOptionV5Dto> options = p.getOptions().stream()
                .filter(o -> !Boolean.FALSE.equals(o.getIsActive()) && PriceResolver.listPrice(o) != null
                        && o.getDurationMonths() != null && o.getDurationMonths() > 0)
                .sorted(Comparator.comparing(PackageOption::getDurationMonths))
                .map(o -> new PackageOptionV5Dto(o.getId(), o.getDurationMonths(), toPricing(o, campaign, userId)))
                .toList();
        return new PackageV5Dto(p.getId(), p.getName(), p.getCurrency(), p.getSortOrder(), options);
    }

    private PlanPricingDto toPricing(PackageOption option, PricingCampaign campaign, Long userId) {
        PricingDto p = campaignService.computePricing(option, campaign, userId);
        OffsetDateTime discountEndsAt = null;
        if (p.campaignApplied() && campaign != null) {
            // For price-derived campaigns, expose option window end; fallback to campaign end.
            if (campaignService.isPriceDerivedCampaign(campaign) && option.getDiscountEndAt() != null) {
                discountEndsAt = option.getDiscountEndAt();
            } else {
                discountEndsAt = campaign.getEndsAt();
            }
        }
        if (discountEndsAt != null) {
            // Always serialize with Baku's +04:00 offset so mobile countdown parsing is stable.
            discountEndsAt = discountEndsAt.atZoneSameInstant(ZoneId.of("Asia/Baku")).toOffsetDateTime();
        }
        BigDecimal discountPercent = p.discountPercent() != null && p.discountPercent().signum() > 0 ? p.discountPercent() : null;
        BigDecimal discountedPrice = p.campaignApplied() ? p.finalPrice() : null;
        BigDecimal monthlyDiscounted = p.campaignApplied() ? p.monthlyPrice() : null;
        return new PlanPricingDto(
                p.listPrice(),
                discountedPrice,
                discountPercent,
                p.monthlyListPrice(),
                monthlyDiscounted,
                p.savedAmount(),
                p.campaignApplied(),
                discountEndsAt,
                p.campaignApplied() ? p.campaignId() : null);
    }
}