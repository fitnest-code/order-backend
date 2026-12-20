package az.fitnest.order.landing;

import az.fitnest.order.util.PriceResolver;
import az.fitnest.order.landing.LandingPackages.Option;
import az.fitnest.order.landing.LandingPackages.Plan;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.entity.Translation;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.SubscriptionRepository;
import az.fitnest.order.repository.TranslationRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Plans at the price everybody sees. Offers for one customer are left out: this answer is shared by all visitors. */
@Slf4j
@Component
@RequiredArgsConstructor
class LandingPackageLoader {

    private final EntityManager entityManager;
    private final SubscriptionPackageRepository packages;
    private final TranslationRepository translations;
    private final SubscriptionRepository subscriptions;

    @Transactional(readOnly = true)
    public LandingPackages load(LandingLanguage language) {
        entityManager.unwrap(Session.class).setSubselectFetchingEnabled(true);
        Map<String, String> translated = new HashMap<>();
        for (Translation row : translations.findByEntityTypeInAndLanguageCode(
                List.of("SUBSCRIPTIONPACKAGE", "PLANBENEFIT"), language.name())) {
            translated.put(row.getEntityType() + '|' + row.getEntityId(), row.getFieldValue());
        }
        List<SubscriptionPackage> shown = packages.findByIsActiveTrueOrdered();
        Long popular = mostPopular(shown, liveCounts());
        return new LandingPackages(shown.stream()
                .map(plan -> plan(plan, translated, plan.getId().equals(popular))).toList());
    }

    /** A failed count only hides the "most popular" mark: the plans still show. */
    private List<Object[]> liveCounts() {
        try {
            return subscriptions.countLivePerPackage();
        } catch (RuntimeException e) {
            log.warn("Could not count subscriptions per plan for the website", e);
            return List.of();
        }
    }

    /**
     * The shown plan with the most subscriptions in use, or null when none has any. A tie goes to the higher plan
     * (later in {@code shown}, which is lowest tier first).
     */
    static Long mostPopular(List<SubscriptionPackage> shown, List<Object[]> counts) {
        Map<Long, Long> perPlan = new HashMap<>();
        for (Object[] row : counts) {
            if (row[0] != null) {
                perPlan.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
            }
        }
        Long best = null;
        long most = 0;
        for (SubscriptionPackage plan : shown) {
            long count = perPlan.getOrDefault(plan.getId(), 0L);
            if (count > 0 && count >= most) {
                best = plan.getId();
                most = count;
            }
        }
        return best;
    }

    private static Plan plan(SubscriptionPackage plan, Map<String, String> translated, boolean popular) {
        return new Plan(
                plan.getId(),
                text(translated, "SUBSCRIPTIONPACKAGE|" + plan.getId(), plan.getName()),
                plan.getBenefits().stream().map(benefit -> text(translated,
                        "PLANBENEFIT|" + plan.getId() + '_' + benefit.getDescription(), benefit.getDescription()))
                        .toList(),
                plan.getOptions().stream()
                        .filter(option -> !Boolean.FALSE.equals(option.getIsActive())
                                && option.getPriceStandard() != null && option.getDurationMonths() != null)
                        .sorted(Comparator.comparing(PackageOption::getDurationMonths))
                        .map(option -> option(plan, option))
                        .toList(),
                popular);
    }

    static Option option(SubscriptionPackage plan, PackageOption option) {
        Integer visits = option.getEntryLimit() != null ? option.getEntryLimit() : plan.getEntryLimit();
        return new Option(
                option.getId(),
                option.getDurationMonths(),
                visits == null ? 0 : visits,
                option.getPriceStandard(),
                PriceResolver.payablePrice(option),
                plan.getCurrency());
    }

    private static String text(Map<String, String> translated, String key, String azerbaijani) {
        String value = translated.get(key);
        return value == null || value.isBlank() ? azerbaijani : value;
    }
}
