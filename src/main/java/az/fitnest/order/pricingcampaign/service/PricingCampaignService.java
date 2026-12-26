package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.util.PriceResolver;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.Subscription;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.entity.promo.PromoGrantStatus;
import az.fitnest.order.pricingcampaign.dto.*;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignStatus;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRedemptionRepository;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRepository;
import az.fitnest.order.repository.SubscriptionFreezeRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import az.fitnest.order.repository.promo.PromoCampaignRepository;
import az.fitnest.order.repository.promo.PromoGrantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PricingCampaignService {

    // Default keeps behaviour; override with fitnest.campaigns.bakcell.promo-code in application.yml.
    @org.springframework.beans.factory.annotation.Value("${fitnest.campaigns.bakcell.promo-code:BAKCELL20}")
    private String bakcellPromoCode = "BAKCELL20";
    private static final List<String> ACTIVE_OR_FROZEN = List.of("ACTIVE", "FROZEN");
    // PENDING = a purchase already queued behind the running subscription.
    private static final List<String> QUEUED = List.of("PENDING");
    public static final String YENI_IL_2027_CODE = "yeni_il_2027";
    private static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    private static final OffsetDateTime YENI_IL_2027_ELIGIBILITY_CUTOFF =
            OffsetDateTime.of(2027, 1, 31, 23, 59, 59, 0, ZoneOffset.ofHours(4));
    /** Canonical window of the Yeni il 2027 campaign (Asia/Baku). */
    public static final OffsetDateTime YENI_IL_2027_START =
            OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneOffset.ofHours(4));
    public static final OffsetDateTime YENI_IL_2027_END =
            OffsetDateTime.of(2027, 1, 31, 23, 59, 59, 0, ZoneOffset.ofHours(4));

    private final PricingCampaignRepository campaignRepository;
    private final PricingCampaignRedemptionRepository redemptionRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionFreezeRepository subscriptionFreezeRepository;
    private final SubscriptionPackageRepository packageRepository;
    private final PromoCampaignRepository promoCampaignRepository;
    private final PromoGrantRepository promoGrantRepository;

    @Transactional(readOnly = true)
    public Optional<PricingCampaign> findActiveCampaign() {
        OffsetDateTime now = OffsetDateTime.now();
        return campaignRepository.findByStatus(PricingCampaignStatus.ACTIVE)
                .stream()
                .filter(c -> PricingMath.isActiveAt(c, now))
                .max(Comparator.comparing(PricingCampaign::getStartsAt));
    }

    @Transactional(readOnly = true)
    public Optional<ActivePricingCampaignDto> findActiveForUser(Long userId) {
        return findActiveForUser(userId, "az");
    }

    @Transactional(readOnly = true)
    public Optional<ActivePricingCampaignDto> findActiveForUser(Long userId, String language) {
        return findActiveCampaign().flatMap(c -> {
            if (isPriceDerivedCampaign(c) && !isEligibleForCampaign(c, userId)) {
                return Optional.empty();
            }
            return Optional.of(toDto(c, userId, hasActiveOrFrozenSub(userId), language));
        });
    }

    /**
     * Same per-user DTO as /active for an already-resolved campaign; lets the landing screen reuse
     * eligible/usedByUser without resolving the campaign twice.
     */
    @Transactional(readOnly = true)
    public ActivePricingCampaignDto describe(PricingCampaign campaign, Long userId) {
        return describe(campaign, userId, "az");
    }

    @Transactional(readOnly = true)
    public ActivePricingCampaignDto describe(PricingCampaign campaign, Long userId, String language) {
        return toDto(campaign, userId, hasActiveOrFrozenSub(userId), language);
    }

    /** Campaign whose discount may actually be applied to this user right now (active, eligible, not yet used). */
    @Transactional(readOnly = true)
    public Optional<PricingCampaign> applicableCampaign(Long userId) {
        return findActiveCampaign().filter(c -> canUse(c, userId));
    }

    @Transactional(readOnly = true)
    public PricingDto computePricing(BigDecimal listPrice, int months, Long userId) {
        return computePricing(listPrice, months, applicableCampaign(userId).orElse(null), null);
    }

    @Transactional(readOnly = true)
    public PricingDto computePricing(BigDecimal listPrice, int months, Long userId, Long packageId) {
        return computePricing(listPrice, months, applicableCampaign(userId).orElse(null), packageId);
    }

    /** Overload for callers pricing many options: resolve the campaign once, then reuse it. */
    public PricingDto computePricing(BigDecimal listPrice, int months, PricingCampaign campaign) {
        return computePricing(listPrice, months, campaign, null);
    }

    public PricingDto computePricing(BigDecimal listPrice, int months, PricingCampaign campaign, Long packageId) {
        BigDecimal percent = campaign == null ? BigDecimal.ZERO
                : PricingMath.percentFor(campaign.getDiscounts(), months, packageId);
        boolean applied = percent.signum() > 0;
        BigDecimal list = PricingMath.round2(listPrice);
        BigDecimal fin = applied ? PricingMath.finalPrice(list, percent) : list;
        return new PricingDto(list, fin, PricingMath.savedAmount(list, fin), percent,
                PricingMath.perMonth(fin, months), PricingMath.perMonth(list, months),
                applied, applied ? campaign.getId() : null);
    }

    /** Option-based pricing for callers that hold the PackageOption (gRPC charge lookup): same rule as checkout. */
    @Transactional(readOnly = true)
    public PricingDto computeOptionPricing(PackageOption option, Long userId, Long packageId) {
        PricingCampaign campaign = applicableCampaign(userId).orElse(null);
        if (campaign != null && isPriceDerivedCampaign(campaign)) {
            return computePricing(option, campaign, userId);
        }
        BigDecimal list = option != null ? PriceResolver.listPrice(option) : null;
        int months = option != null && option.getDurationMonths() != null ? option.getDurationMonths() : 1;
        return computePricing(list, months, campaign, packageId);
    }

    /**
     * Price-derived campaign pricing: percent is derived from admin-set discounted campaign price and window.
     * Falls back to legacy percent-based campaign discounts for other campaigns.
     */
    public PricingDto computePricing(PackageOption option, PricingCampaign campaign, Long userId) {
        BigDecimal list = PricingMath.round2(PriceResolver.listPrice(option));
        int months = option.getDurationMonths() != null ? option.getDurationMonths() : 1;
        if (campaign != null && isPriceDerivedCampaign(campaign)) {
            BigDecimal discounted = resolveDiscountedPrice(option, campaign, userId, OffsetDateTime.now());
            BigDecimal percent = derivePercent(list, discounted);
            boolean applied = discounted != null && percent != null && percent.signum() > 0;
            BigDecimal fin = applied ? PricingMath.round2(discounted) : list;
            BigDecimal pct = applied ? percent : BigDecimal.ZERO;
            return new PricingDto(list, fin, PricingMath.savedAmount(list, fin), pct,
                    PricingMath.perMonth(fin, months), PricingMath.perMonth(list, months),
                    applied, applied ? campaign.getId() : null);
        }
        Long packageId = option.getSubscriptionPackage() != null ? option.getSubscriptionPackage().getId() : null;
        return computePricing(list, months, campaign, packageId);
    }

    /** Idempotent: a duplicate (campaign, user) is silently ignored by the DB. Refunds never reverse it. */
    @Transactional
    public void markRedeemed(Long userId, UUID campaignId, String orderId) {
        redemptionRepository.insertIgnoreDuplicate(campaignId, userId, orderId);
    }

    @Transactional(readOnly = true)
    public SubscriptionHomeStateDto homeState(Long userId) {
        return homeState(userId, "az");
    }

    @Transactional(readOnly = true)
    public SubscriptionHomeStateDto homeState(Long userId, String language) {
        Optional<PricingCampaign> campaign = findActiveCampaign();
        boolean hasSub = hasActiveOrFrozenSub(userId);
        PricingCampaign pricingBasis = campaign.filter(c -> canUse(c, userId)).orElse(null);
        ActivePricingCampaignDto dto = campaign
                .filter(c -> !isPriceDerivedCampaign(c) || isEligibleForCampaign(c, userId))
                .map(c -> toDto(c, userId, hasSub, language))
                .orElse(null);
        return new SubscriptionHomeStateDto(hasSub, dto != null && dto.showCountdown(), dto,
                startingFrom(pricingBasis), dto != null ? dto.nextPurchaseOffer() : null);
    }

    private ActivePricingCampaignDto toDto(PricingCampaign c, Long userId, boolean hasActiveOrFrozenSub, String language) {
        boolean priceDerived = isPriceDerivedCampaign(c);
        boolean yeniIlCode = isYeniIlCampaign(c);
        boolean used = !priceDerived && userId != null && usedByUser(c.getId(), userId);
        boolean eligible = isEligibleForCampaign(c, userId);
        boolean pending = userId != null && subscriptionRepository.existsByUserIdAndStatusIn(userId, QUEUED);
        List<PricingDiscountDto> tiers = resolveDiscounts(c);
        Integer maxPercent = resolveMaxPercent(c, tiers);
        boolean nextPurchase = priceDerived ? eligible : PricingMath.nextPurchaseAvailable(true, hasActiveOrFrozenSub, pending, used);
        NextPurchaseOfferDto offer = new NextPurchaseOfferDto(nextPurchase, c.getId(), tiers);
        // SCRUM-324: Yeni il 2027 (code-based) is presented with legacy BLACK_FRIDAY type for mobile compatibility.
        String displayType = yeniIlCode ? "BLACK_FRIDAY" : c.getType();
        boolean showCountdown = priceDerived
                ? isInLast7Days(java.time.OffsetDateTime.now(), c.getEndsAt()) && eligible
                : PricingMath.showCountdown(true, hasActiveOrFrozenSub, java.time.OffsetDateTime.now(), c.getEndsAt());
        return new ActivePricingCampaignDto(c.getId(), c.getCode(), displayType, c.getStartsAt(), c.getEndsAt(),
                maxPercent, tiers, eligible, used,
                showCountdown, offer,
                pickLocalized(language, c.getNameAz(), c.getNameRu(), c.getNameEn()),
                pickLocalized(language, c.getBannerTitleAz(), c.getBannerTitleRu(), c.getBannerTitleEn()),
                firstNonBlank(pickLocalized(language, c.getBannerImageUrlAz(), c.getBannerImageUrlRu(), c.getBannerImageUrlEn()), c.getBannerImageUrl()),
                c.getBannerImageUrlDark(),
                firstNonBlank(pickLocalized(language, c.getStoryImageUrlAz(), c.getStoryImageUrlRu(), c.getStoryImageUrlEn()), c.getStoryImageUrl()));
    }

    /** Prefer requested locale, then AZ, then any non-blank. */
    static String pickLocalized(String language, String az, String ru, String en) {
        String lang = language == null ? "az" : language.trim().toLowerCase();
        if (lang.startsWith("ru")) return firstNonBlank(ru, az, en);
        if (lang.startsWith("en")) return firstNonBlank(en, az, ru);
        return firstNonBlank(az, en, ru);
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private boolean canUse(PricingCampaign c, Long userId) {
        if (isPriceDerivedCampaign(c)) {
            return isEligibleForCampaign(c, userId);
        }
        return PricingMath.isEligible(hasBakcell20Grant(userId)) && (userId == null || !usedByUser(c.getId(), userId));
    }

    private boolean hasActiveOrFrozenSub(Long userId) {
        return userId != null && subscriptionRepository.existsByUserIdAndStatusIn(userId, ACTIVE_OR_FROZEN);
    }

    private boolean usedByUser(UUID campaignId, Long userId) {
        return redemptionRepository.existsByCampaignIdAndUserId(campaignId, userId);
    }

    /**
     * An un-redeemed, un-revoked BAKCELL20 grant means the user is on the partner deal. Read-only use of the
     * existing promo tables; the promo module itself is untouched.
     */
    boolean hasBakcell20Grant(Long userId) {
        return promoCampaignRepository.findByCodeNormalized(bakcellPromoCode)
                .flatMap(pc -> promoGrantRepository.findByCampaignIdAndUserId(pc.getId(), userId))
                .map(g -> g.getStatus() == PromoGrantStatus.GRANTED || g.getStatus() == PromoGrantStatus.RESERVED)
                .orElse(false);
    }

    static boolean isYeniIlCampaign(PricingCampaign campaign) {
        return campaign != null && isYeniIlCampaignCode(campaign.getCode());
    }

    public static boolean isYeniIlCampaignCode(String code) {
        return code != null && YENI_IL_2027_CODE.equalsIgnoreCase(code.trim());
    }

    public static boolean isPriceDerivedCampaignCode(String code) {
        // Backward compatible: existing Yeni il 2027 campaign is price-derived by code.
        return isYeniIlCampaignCode(code);
    }

    public static boolean isPriceDerivedCampaignType(String type) {
        return type != null && "PRICE_DERIVED".equalsIgnoreCase(type.trim());
    }

    /** Price-derived campaigns are governed by subscription eligibility, not a one-shot redemption row. */
    public boolean isYeniIlCampaign(UUID campaignId) {
        return campaignId != null && campaignRepository.findById(campaignId)
                .map(PricingCampaignService::isYeniIlCampaign).orElse(false);
    }

    public boolean isPriceDerivedCampaign(UUID campaignId) {
        return campaignId != null && campaignRepository.findById(campaignId)
                .map(this::isPriceDerivedCampaign).orElse(false);
    }

    static boolean isCampaignWindowActive(PricingCampaign campaign, OffsetDateTime now) {
        if (campaign == null || campaign.getStartsAt() == null || campaign.getEndsAt() == null) return false;
        OffsetDateTime n = now != null ? now : OffsetDateTime.now();
        return !n.isBefore(campaign.getStartsAt()) && !n.isAfter(campaign.getEndsAt());
    }

    static boolean isInLast7Days(OffsetDateTime now, OffsetDateTime endsAt) {
        if (now == null || endsAt == null) return false;
        OffsetDateTime showFrom = endsAt.minusDays(7);
        return !now.isBefore(showFrom) && !now.isAfter(endsAt);
    }

    public boolean isPriceDerivedCampaign(PricingCampaign campaign) {
        if (campaign == null) return false;
        // Backward compatible with existing Yeni il 2027 records; future campaigns can be configured by type.
        return isPriceDerivedCampaignType(campaign.getType()) || isYeniIlCampaignCode(campaign.getCode());
    }

    public static boolean isPriceDerivedCampaign(String code, String type) {
        return isPriceDerivedCampaignType(type) || isPriceDerivedCampaignCode(code);
    }

    /**
     * Effective discount tiers for a campaign: legacy campaigns keep their stored admin tiers, while
     * price-derived campaigns (Yeni il 2027) derive one month-tier per duration from the active plan
     * options' {@code campaign_price_discounted} (max percent across packages, {@code packageId = null}).
     */
    @Transactional(readOnly = true)
    public List<PricingDiscountDto> resolveDiscounts(PricingCampaign campaign) {
        if (campaign == null) return List.of();
        if (!isPriceDerivedCampaign(campaign)) {
            return campaign.getDiscounts().stream()
                    .map(d -> new PricingDiscountDto(d.getMonths(), d.getPercent(), d.getPackageId()))
                    .toList();
        }
        if (packageRepository == null) return List.of();
        Map<Integer, BigDecimal> bestByMonth = new TreeMap<>();
        List<SubscriptionPackage> packages = packageRepository.findByIsActiveTrueWithOptions();
        if (packages != null) {
            for (SubscriptionPackage pkg : packages) {
                if (pkg == null || pkg.getOptions() == null) continue;
                for (PackageOption option : pkg.getOptions()) {
                    if (option == null || Boolean.FALSE.equals(option.getIsActive())) continue;
                    Integer months = option.getDurationMonths();
                    if (months == null || months < 2) continue;
                    BigDecimal percent = derivePercent(option.getPriceStandard(), option.getCampaignPriceDiscounted());
                    if (percent == null || percent.signum() <= 0) continue;
                    bestByMonth.merge(months, percent, (a, b) -> a.compareTo(b) >= 0 ? a : b);
                }
            }
        }
        return bestByMonth.entrySet().stream()
                .map(e -> new PricingDiscountDto(e.getKey(), e.getValue(), null))
                .toList();
    }

    public Integer resolveMaxPercent(PricingCampaign campaign) {
        return resolveMaxPercent(campaign, resolveDiscounts(campaign));
    }

    public Integer resolveMaxPercent(PricingCampaign campaign, List<PricingDiscountDto> discounts) {
        if (campaign == null) return 0;
        if (!isPriceDerivedCampaign(campaign)) return campaign.getMaxPercent();
        if (discounts == null) return 0;
        return discounts.stream()
                .map(PricingDiscountDto::percent)
                .filter(Objects::nonNull)
                .max(BigDecimal::compareTo)
                .map(BigDecimal::intValue)
                .orElse(0);
    }

    public boolean isEligibleForCampaign(PricingCampaign campaign, Long userId) {
        if (campaign == null) return false;
        if (isPriceDerivedCampaign(campaign)) {
            return userId != null && isEligibleBySubscriptionEnd(userId, campaign.getEndsAt());
        }
        return userId == null || PricingMath.isEligible(hasBakcell20Grant(userId));
    }

    /** No active/frozen sub, or one whose effective end is after the campaign cutoff, qualifies. */
    boolean isEligibleBySubscriptionEnd(Long userId) {
        OffsetDateTime cutoff = findActiveCampaign()
                .filter(this::isPriceDerivedCampaign)
                .map(PricingCampaign::getEndsAt)
                .orElse(YENI_IL_2027_ELIGIBILITY_CUTOFF);
        return isEligibleBySubscriptionEnd(userId, cutoff);
    }

    boolean isEligibleBySubscriptionEnd(Long userId, OffsetDateTime cutoff) {
        OffsetDateTime effectiveCutoff = cutoff != null ? cutoff : YENI_IL_2027_ELIGIBILITY_CUTOFF;
        return subscriptionRepository.findByUserId(userId).stream()
                .filter(sub -> sub != null && sub.getStatus() != null)
                .filter(sub -> {
                    String status = sub.getStatus().trim().toUpperCase();
                    return "ACTIVE".equals(status) || "FROZEN".equals(status);
                })
                .noneMatch(sub -> {
                    LocalDateTime effectiveEnd = effectiveSubscriptionEnd(sub);
                    return effectiveEnd != null
                            && effectiveEnd.atZone(BAKU).toOffsetDateTime().isAfter(effectiveCutoff);
                });
    }

    private LocalDateTime effectiveSubscriptionEnd(Subscription sub) {
        if ("FROZEN".equalsIgnoreCase(String.valueOf(sub.getStatus()).trim())) {
            Optional<az.fitnest.order.model.entity.SubscriptionFreeze> activeFreeze =
                    subscriptionFreezeRepository.findBySubscriptionIdAndStatus(sub.getSubscriptionId(), az.fitnest.order.model.enums.FreezeStatus.ACTIVE);
            if (activeFreeze.isPresent()) {
                az.fitnest.order.model.entity.SubscriptionFreeze freeze = activeFreeze.get();
                if (freeze.getExpiryBefore() != null && freeze.getRequestedDays() > 0) {
                    return freeze.getExpiryBefore().plusDays(freeze.getRequestedDays());
                }
                if (freeze.getExpiryAfter() != null) return freeze.getExpiryAfter();
                if (freeze.getPlanEndAt() != null && freeze.getExpiryBefore() != null) {
                    // Conservative fallback: projected extension by planned freeze length.
                    long days = java.time.temporal.ChronoUnit.DAYS.between(freeze.getStartAt().toLocalDate(), freeze.getPlanEndAt().toLocalDate());
                    if (days > 0) return freeze.getExpiryBefore().plusDays(days);
                }
            }
        }
        return sub.getEndAt();
    }

    public boolean isCampaignDiscountActive(PackageOption option, OffsetDateTime now) {
        if (option == null || option.getCampaignPriceDiscounted() == null
                || option.getDiscountStartAt() == null || option.getDiscountEndAt() == null) {
            return false;
        }
        OffsetDateTime n = now != null ? now : OffsetDateTime.now();
        return !n.isBefore(option.getDiscountStartAt()) && !n.isAfter(option.getDiscountEndAt());
    }

    public BigDecimal resolveDiscountedPrice(PackageOption option, PricingCampaign campaign, Long userId, OffsetDateTime now) {
        if (option == null || campaign == null || !isPriceDerivedCampaign(campaign)) return null;
        if (!isCampaignWindowActive(campaign, now)) return null;
        if (!isEligibleForCampaign(campaign, userId)) return null;
        if (option.getDurationMonths() == null || option.getDurationMonths() == 1) return null;
        if (!isCampaignDiscountActive(option, now)) return null;
        BigDecimal base = option.getPriceStandard();
        BigDecimal discounted = option.getCampaignPriceDiscounted();
        if (base == null || discounted == null) return null;
        if (discounted.compareTo(BigDecimal.ZERO) <= 0 || discounted.compareTo(base) >= 0) return null;
        return discounted;
    }

    public BigDecimal derivePercent(BigDecimal basePrice, BigDecimal discountedPrice) {
        if (basePrice == null || discountedPrice == null || basePrice.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        if (discountedPrice.compareTo(BigDecimal.ZERO) <= 0 || discountedPrice.compareTo(basePrice) >= 0) {
            return null;
        }
        return basePrice.subtract(discountedPrice)
                .multiply(BigDecimal.valueOf(100))
                .divide(basePrice, 0, RoundingMode.HALF_UP);
    }

    private StartingFromDto startingFrom(PricingCampaign campaign) {
        record Candidate(PricingDto pricing, int months, String currency) {}
        return packageRepository.findByIsActiveTrueWithOptions().stream()
                .flatMap(p -> p.getOptions().stream()
                        .filter(o -> !Boolean.FALSE.equals(o.getIsActive()) && PriceResolver.listPrice(o) != null
                                && o.getDurationMonths() != null && o.getDurationMonths() > 0)
                        .map(o -> {
                            PricingDto pricing = (campaign != null && isPriceDerivedCampaign(campaign))
                                    ? computePricingForDisplayWindow(o, campaign)
                                    : computePricing(PriceResolver.listPrice(o), o.getDurationMonths(), campaign, p.getId());
                            return new Candidate(pricing, o.getDurationMonths(), currencyOf(p));
                        }))
                .min(Comparator.comparing(c -> c.pricing().monthlyPrice()))
                .map(c -> new StartingFromDto(c.pricing().monthlyPrice(), c.pricing().monthlyListPrice(),
                        c.months(), c.currency()))
                .orElse(null);
    }

    /**
     * Display-only pricing for a price-derived campaign window (no per-user eligibility), used for startingFrom teaser.
     */
    private PricingDto computePricingForDisplayWindow(PackageOption option, PricingCampaign campaign) {
        BigDecimal list = PricingMath.round2(PriceResolver.listPrice(option));
        int months = option.getDurationMonths() != null ? option.getDurationMonths() : 1;
        boolean windowActive = isCampaignWindowActive(campaign, OffsetDateTime.now());
        boolean optionWindowActive = isCampaignDiscountActive(option, OffsetDateTime.now());
        BigDecimal discounted = (windowActive && optionWindowActive) ? option.getCampaignPriceDiscounted() : null;
        BigDecimal percent = derivePercent(list, discounted);
        boolean applied = discounted != null && percent != null && percent.signum() > 0 && months != 1;
        BigDecimal fin = applied ? PricingMath.round2(discounted) : list;
        BigDecimal pct = applied ? percent : BigDecimal.ZERO;
        return new PricingDto(list, fin, PricingMath.savedAmount(list, fin), pct,
                PricingMath.perMonth(fin, months), PricingMath.perMonth(list, months),
                applied, applied ? campaign.getId() : null);
    }

    private static String currencyOf(SubscriptionPackage p) {
        return p.getCurrency() != null ? p.getCurrency() : "AZN";
    }
}
