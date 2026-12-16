package az.fitnest.order.landing;

import az.fitnest.order.landing.LandingPackages.Option;
import az.fitnest.order.landing.LandingPackages.Plan;
import az.fitnest.order.model.entity.PackageOption;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.model.entity.Translation;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.repository.TranslationRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Plans at the price everybody sees. Offers for one customer are left out: this answer is shared by all visitors. */
@Component
@RequiredArgsConstructor
class LandingPackageLoader {

    private final EntityManager entityManager;
    private final SubscriptionPackageRepository packages;
    private final TranslationRepository translations;

    @Transactional(readOnly = true)
    public LandingPackages load(LandingLanguage language) {
        entityManager.unwrap(Session.class).setSubselectFetchingEnabled(true);
        Map<String, String> translated = new HashMap<>();
        for (Translation row : translations.findByEntityTypeInAndLanguageCode(
                List.of("SUBSCRIPTIONPACKAGE", "PLANBENEFIT"), language.name())) {
            translated.put(row.getEntityType() + '|' + row.getEntityId(), row.getFieldValue());
        }
        return new LandingPackages(packages.findByIsActiveTrueOrdered().stream()
                .map(plan -> plan(plan, translated)).toList());
    }

    private static Plan plan(SubscriptionPackage plan, Map<String, String> translated) {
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
                        .toList());
    }

    static Option option(SubscriptionPackage plan, PackageOption option) {
        Integer visits = option.getEntryLimit() != null ? option.getEntryLimit() : plan.getEntryLimit();
        return new Option(
                option.getId(),
                option.getDurationMonths(),
                visits == null ? 0 : visits,
                option.getPriceStandard(),
                option.getPriceDiscounted() != null ? option.getPriceDiscounted() : option.getPriceStandard(),
                plan.getCurrency());
    }

    private static String text(Map<String, String> translated, String key, String azerbaijani) {
        String value = translated.get(key);
        return value == null || value.isBlank() ? azerbaijani : value;
    }
}
