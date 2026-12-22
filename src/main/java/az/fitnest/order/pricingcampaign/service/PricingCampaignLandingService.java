package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.util.PriceResolver;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.pricingcampaign.dto.ActivePricingCampaignDto;
import az.fitnest.order.pricingcampaign.dto.CampaignLandingDto;
import az.fitnest.order.pricingcampaign.dto.CampaignLandingDto.Cta;
import az.fitnest.order.pricingcampaign.dto.CampaignLandingDto.Header;
import az.fitnest.order.pricingcampaign.dto.CampaignLandingDto.Option;
import az.fitnest.order.pricingcampaign.dto.CampaignLandingDto.PackagePrice;
import az.fitnest.order.pricingcampaign.dto.PricingDto;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignDiscount;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignLandingI18n;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignLandingI18nRepository;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.service.TranslationService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Builds the ready-to-bind pricing-campaign intro screen so mobile does not stitch /active + v4 packages
 * and compose strings itself. Pricing deliberately reuses {@link PricingCampaignService#computePricing}
 * (the same math as v4 catalog and checkout preview).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PricingCampaignLandingService {

    static final String FALLBACK_LOCALE = "az";
    // Campaign windows are defined in Baku time; render dates there regardless of server zone.
    private static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final PricingCampaignService campaignService;
    private final PricingCampaignLandingI18nRepository landingRepository;
    private final SubscriptionPackageRepository packageRepository;
    private final TranslationService translationService;
    private final ObjectMapper objectMapper;

    /** Empty when no campaign is active (controller maps that to a 200 null body, like /active). */
    @Transactional(readOnly = true)
    public Optional<CampaignLandingDto> findActiveLanding(Long userId, String language) {
        String locale = normalizeLocale(language);
        return campaignService.findActiveCampaign()
                .filter(c -> !campaignService.isPriceDerivedCampaign(c) || campaignService.isEligibleForCampaign(c, userId))
                .map(c -> build(c, userId, locale));
    }

    private CampaignLandingDto build(PricingCampaign c, Long userId, String locale) {
        ActivePricingCampaignDto state = campaignService.describe(c, userId, locale);
        // DB rows are preferred (ops-editable). If Flyway/seed never ran â€” DEV once had an empty
        // Hibernate-created table â€” fall back to built-in design copy so mobile never gets header:{}.
        PricingCampaignLandingI18n copy = findCopy(c, locale).orElseGet(() -> {
            log.warn("pricing_campaign_landing_i18n missing for campaign={} locale={}; using built-in copy",
                    c.getCode(), locale);
            return builtInCopy(c.getId(), locale);
        });
        String resolvedLocale = copy.getLocale();
        Map<String, String> vars = Map.of(
                "name", state.name() != null ? state.name() : c.getCode(),
                "monthsList", monthsList(c),
                "maxPercent", String.valueOf(c.getMaxPercent()),
                "startsAt", formatDate(c.getStartsAt()),
                "endsAt", formatDate(c.getEndsAt()),
                "endsAtTime", c.getEndsAt().atZoneSameInstant(BAKU).format(TIME));

        Header header = new Header(render(copy.getTitle(), vars), render(copy.getHeadline(), vars),
                render(copy.getSubtitle(), vars));
        List<String> terms = parseTerms(copy.getTermsJson()).stream().map(t -> render(t, vars)).toList();
        Cta cta = new Cta(render(copy.getCtaTitle(), vars));

        return new CampaignLandingDto(c.getId(), c.getCode(), resolvedLocale, c.getStartsAt(), c.getEndsAt(),
                c.getMaxPercent(), state.eligible(), state.usedByUser(), header,
                buildOptions(c, copy.getOptionLabelTemplate(), vars, locale, userId),
                terms, cta);
    }

    /** Requested locale first, AZ as the guaranteed-seeded fallback. */
    private Optional<PricingCampaignLandingI18n> findCopy(PricingCampaign c, String locale) {
        Optional<PricingCampaignLandingI18n> exact = landingRepository.findByCampaignIdAndLocale(c.getId(), locale);
        if (exact.isPresent() || FALLBACK_LOCALE.equals(locale)) return exact;
        return landingRepository.findByCampaignIdAndLocale(c.getId(), FALLBACK_LOCALE);
    }

    /** Discount tiers as "3, 6, 12" for copy templates; built from the campaign, never hardcoded. */
    static String monthsList(PricingCampaign c) {
        return c.getDiscounts().stream().map(PricingCampaignDiscount::getMonths).filter(m -> m != null && m > 1)
                .distinct().sorted().map(String::valueOf).collect(java.util.stream.Collectors.joining(", "));
    }

    /** Generic defaults (name and tiers come from the campaign) when the i18n table has no row (seed skipped / Hibernate-only schema). */
    static PricingCampaignLandingI18n builtInCopy(UUID campaignId, String locale) {
        String loc = normalizeLocale(locale);
        PricingCampaignLandingI18n i = new PricingCampaignLandingI18n();
        i.setCampaignId(campaignId);
        i.setLocale(loc);
        switch (loc) {
            case "en" -> {
                i.setTitle("{name}");
                i.setHeadline("Up to {maxPercent}% off!");
                i.setSubtitle("Get {monthsList} month memberships at the {name} price.");
                i.setOptionLabelTemplate("Get {months} months - {percent} % off");
                i.setCtaTitle("Choose your plan");
                i.setTermsJson("[\"Campaign is valid {startsAt}â€“{endsAt} ({endsAt} {endsAtTime}, Baku time).\","
                        + "\"1-month subscriptions are not included.\","
                        + "\"Each user can use the offer once.\","
                        + "\"FitCoin is applied to the discounted amount.\","
                        + "\"The discount is applied automatically at payment.\"]");
            }
            case "ru" -> {
                i.setTitle("{name}");
                i.setHeadline("Ð¡ÐºÐ¸Ð´ÐºÐ¸ Ð´Ð¾ {maxPercent}%!");
                i.setSubtitle("ÐŸÑ€Ð¸Ð¾Ð±Ñ€ÐµÑ‚Ð°Ð¹Ñ‚Ðµ Ð°Ð±Ð¾Ð½ÐµÐ¼ÐµÐ½Ñ‚Ñ‹ Ð½Ð° {monthsList} Ð¼ÐµÑ. Ð¿Ð¾ Ñ†ÐµÐ½Ðµ ÐºÐ°Ð¼Ð¿Ð°Ð½Ð¸Ð¸ Â«{name}Â».");
                i.setOptionLabelTemplate("ÐšÑƒÐ¿Ð¸Ñ‚ÑŒ Ð½Ð° {months} Ð¼ÐµÑ. - ÑÐºÐ¸Ð´ÐºÐ° {percent} %");
                i.setCtaTitle("Ð’Ñ‹Ð±Ñ€Ð°Ñ‚ÑŒ Ð¿Ð»Ð°Ð½");
                i.setTermsJson("[\"ÐÐºÑ†Ð¸Ñ Ð´ÐµÐ¹ÑÑ‚Ð²ÑƒÐµÑ‚ {startsAt}â€“{endsAt} ({endsAt} {endsAtTime}, Ð²Ñ€ÐµÐ¼Ñ Ð‘Ð°ÐºÑƒ).\","
                        + "\"ÐœÐµÑÑÑ‡Ð½Ð°Ñ Ð¿Ð¾Ð´Ð¿Ð¸ÑÐºÐ° Ð² Ð°ÐºÑ†Ð¸ÑŽ Ð½Ðµ Ð²Ñ…Ð¾Ð´Ð¸Ñ‚.\","
                        + "\"ÐšÐ°Ð¶Ð´Ñ‹Ð¹ Ð¿Ð¾Ð»ÑŒÐ·Ð¾Ð²Ð°Ñ‚ÐµÐ»ÑŒ Ð¼Ð¾Ð¶ÐµÑ‚ Ð²Ð¾ÑÐ¿Ð¾Ð»ÑŒÐ·Ð¾Ð²Ð°Ñ‚ÑŒÑÑ Ð¾Ð´Ð¸Ð½ Ñ€Ð°Ð·.\","
                        + "\"FitCoin Ð¿Ñ€Ð¸Ð¼ÐµÐ½ÑÐµÑ‚ÑÑ Ðº ÑÑƒÐ¼Ð¼Ðµ ÑÐ¾ ÑÐºÐ¸Ð´ÐºÐ¾Ð¹.\","
                        + "\"Ð¡ÐºÐ¸Ð´ÐºÐ° Ð¿Ñ€Ð¸Ð¼ÐµÐ½ÑÐµÑ‚ÑÑ Ð°Ð²Ñ‚Ð¾Ð¼Ð°Ñ‚Ð¸Ñ‡ÐµÑÐºÐ¸ Ð¿Ñ€Ð¸ Ð¾Ð¿Ð»Ð°Ñ‚Ðµ.\"]");
            }
            default -> {
                i.setLocale(FALLBACK_LOCALE);
                i.setTitle("{name}");
                i.setHeadline("{maxPercent}%-dÉ™k endirim!");
                i.setSubtitle("{monthsList} aylÄ±q abunÉ™liklÉ™ri {name} qiymÉ™ti ilÉ™ al.");
                i.setOptionLabelTemplate("{months} aylÄ±q al - {percent} % endirim");
                i.setCtaTitle("PlanÄ±nÄ± seÃ§");
                i.setTermsJson("[\"Kampaniya {startsAt}â€“{endsAt} ({endsAt} {endsAtTime}, BakÄ± vaxtÄ±) keÃ§É™rlidir.\","
                        + "\"1 aylÄ±q abunÉ™lik kampaniyaya daxil deyil.\","
                        + "\"HÉ™r istifadÉ™Ã§i 1 dÉ™fÉ™ yararlana bilÉ™r.\","
                        + "\"FitCoin endirimli mÉ™blÉ™ÄŸÉ™ tÉ™tbiq olunur.\","
                        + "\"Endirim Ã¶dÉ™niÅŸ zamanÄ± avtomatik tÉ™tbiq olunur.\"]");
            }
        }
        return i;
    }

    private List<Option> buildOptions(PricingCampaign c, String labelTemplate, Map<String, String> vars,
                                      String locale, Long userId) {
        List<SubscriptionPackage> packages = packageRepository.findByIsActiveTrueOrdered();
        Map<Integer, java.math.BigDecimal> maxPercentByMonth = c.getDiscounts().stream()
                .filter(d -> d.getMonths() != null && d.getMonths() > 0
                        && d.getPercent() != null && d.getPercent().signum() > 0)
                .collect(java.util.stream.Collectors.toMap(
                        PricingCampaignDiscount::getMonths,
                        PricingCampaignDiscount::getPercent,
                        (a, b) -> a.compareTo(b) >= 0 ? a : b));
        List<Integer> months = new java.util.ArrayList<>(maxPercentByMonth.keySet());
        if (months.isEmpty() && campaignService.isPriceDerivedCampaign(c)) {
            months.addAll(List.of(3, 6, 12));
        }
        return months.stream()
                .distinct()
                .sorted()
                .map(m -> toOption(m, maxPercentByMonth.getOrDefault(m, java.math.BigDecimal.ZERO), c, packages, labelTemplate, vars, locale, userId))
                // A tier nobody sells (no active package has that month option) would be a dead row in the UI.
                .filter(o -> !o.packages().isEmpty())
                .toList();
    }

    private Option toOption(int months, java.math.BigDecimal displayPercent, PricingCampaign c,
                            List<SubscriptionPackage> packages, String labelTemplate,
                            Map<String, String> vars, String locale, Long userId) {
        List<PackagePrice> prices = packages.stream()
                .flatMap(p -> p.getOptions().stream()
                        .filter(o -> !Boolean.FALSE.equals(o.getIsActive()) && PriceResolver.listPrice(o) != null
                                && o.getDurationMonths() != null && o.getDurationMonths() == months)
                        .sorted(Comparator.comparing(PackageOption::getId))
                        .map(o -> toPackagePrice(p, o, c, locale, userId)))
                .toList();
        java.math.BigDecimal effectivePercent = prices.stream()
                .map(PackagePrice::discountPercent)
                .filter(v -> v != null && v.signum() > 0)
                .max(java.math.BigDecimal::compareTo)
                .orElse(displayPercent != null ? displayPercent : java.math.BigDecimal.ZERO);
        String percent = plain(effectivePercent);
        String label = labelTemplate == null ? null : render(labelTemplate, merge(vars,
                Map.of("months", String.valueOf(months), "percent", percent)));
        // new BigDecimal(plain) avoids Jackson emitting "2E+1" for a stripped 20.00.
        return new Option(months, new BigDecimal(percent), label, prices);
    }

    private PackagePrice toPackagePrice(SubscriptionPackage p, PackageOption o, PricingCampaign c,
                                        String locale, Long userId) {
        // For price-derived campaigns (Yeni il 2027) pricing is derived from admin-set discounted price + eligibility/window.
        // For legacy percent campaigns this keeps existing behaviour.
        PricingDto pricing = campaignService.computePricing(o, c, userId);
        return new PackagePrice(p.getId(), o.getId(), localizedName(p, locale), pricing.listPrice(),
                pricing.finalPrice(), pricing.savedAmount(), p.getCurrency() != null ? p.getCurrency() : "AZN",
                pricing.discountPercent(), pricing.campaignApplied());
    }

    private String localizedName(SubscriptionPackage p, String locale) {
        String translated = translationService.getTranslatedValue(
                "SUBSCRIPTIONPACKAGE", p.getId().toString(), "name", locale.toUpperCase());
        return translated == null || translated.isBlank() ? p.getName() : translated;
    }

    private List<String> parseTerms(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            // Bad ops-edited JSON must not take the whole screen down; log so it gets fixed.
            log.warn("Invalid terms_json on pricing_campaign_landing_i18n: {}", e.getMessage());
            return List.of();
        }
    }

    static String render(String template, Map<String, String> vars) {
        if (template == null) return null;
        String out = template;
        for (Map.Entry<String, String> e : vars.entrySet()) {
            out = out.replace("{" + e.getKey() + "}", e.getValue());
        }
        return out;
    }

    private static Map<String, String> merge(Map<String, String> a, Map<String, String> b) {
        java.util.HashMap<String, String> m = new java.util.HashMap<>(a);
        m.putAll(b);
        return m;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String formatDate(OffsetDateTime t) {
        return t.atZoneSameInstant(BAKU).format(DATE);
    }

    /** UserContext yields AZ/EN/RU; anything else falls back to AZ. */
    static String normalizeLocale(String language) {
        String l = language == null ? "" : language.trim().toLowerCase();
        return l.equals("en") || l.equals("ru") ? l : FALLBACK_LOCALE;
    }
}
