package az.fitnest.order.pricingcampaign.service;

import az.fitnest.order.exception.BadRequestException;
import az.fitnest.order.exception.ConflictException;
import az.fitnest.order.exception.ResourceNotFoundException;
import az.fitnest.order.pricingcampaign.dto.AdminPricingCampaignLandingLocaleDto;
import az.fitnest.order.pricingcampaign.dto.AdminPricingCampaignLandingResponse;
import az.fitnest.order.pricingcampaign.dto.AdminPricingCampaignRequest;
import az.fitnest.order.pricingcampaign.dto.AdminPricingCampaignRequest.Localized;
import az.fitnest.order.pricingcampaign.dto.AdminPricingCampaignResponse;
import az.fitnest.order.pricingcampaign.dto.PricingDiscountDto;
import az.fitnest.order.pricingcampaign.entity.PricingCampaign;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignDiscount;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignLandingI18n;
import az.fitnest.order.pricingcampaign.entity.PricingCampaignStatus;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignLandingI18nRepository;
import az.fitnest.order.pricingcampaign.repository.PricingCampaignRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Admin CRUD kept apart from the user-facing service so each stays small. */
@Service
@RequiredArgsConstructor
public class PricingCampaignAdminService {

    private static final Set<String> LANDING_LOCALES = Set.of("az", "en", "ru");

    private final PricingCampaignRepository repository;
    private final PricingCampaignLandingI18nRepository landingRepository;
    private final ObjectMapper objectMapper;
    private final PricingCampaignService campaignService;

    @Transactional(readOnly = true)
    public List<AdminPricingCampaignResponse> list() {
        return repository.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public AdminPricingCampaignResponse get(UUID id) {
        return toResponse(find(id));
    }

    @Transactional
    public AdminPricingCampaignResponse create(AdminPricingCampaignRequest req) {
        if (repository.findByCode(req.code()).isPresent()) throw new ConflictException("error.campaign_code_exists");
        PricingCampaign c = new PricingCampaign();
        c.setId(UUID.randomUUID());
        apply(c, req);
        validateNoOverlap(c);
        return toResponse(repository.save(c));
    }

    @Transactional
    public AdminPricingCampaignResponse update(UUID id, AdminPricingCampaignRequest req) {
        PricingCampaign c = find(id);
        repository.findByCode(req.code()).filter(o -> !o.getId().equals(id))
                .ifPresent(o -> { throw new ConflictException("error.campaign_code_exists"); });
        apply(c, req);
        validateNoOverlap(c);
        return toResponse(repository.save(c));
    }

    @Transactional
    public AdminPricingCampaignResponse activate(UUID id) {
        PricingCampaign c = find(id);
        // Two overlapping ACTIVE campaigns would make "which discount applies" ambiguous.
        validateNoOverlap(c);
        c.setStatus(PricingCampaignStatus.ACTIVE);
        return toResponse(repository.save(c));
    }

    @Transactional
    public AdminPricingCampaignResponse disable(UUID id) {
        PricingCampaign c = find(id);
        c.setStatus(PricingCampaignStatus.DISABLED);
        return toResponse(repository.save(c));
    }

    @Transactional(readOnly = true)
    public AdminPricingCampaignLandingResponse getLanding(UUID campaignId) {
        find(campaignId);
        List<AdminPricingCampaignLandingLocaleDto> locales = landingRepository
                .findByCampaignIdOrderByLocaleAsc(campaignId)
                .stream()
                .map(this::toLandingLocale)
                .toList();
        return new AdminPricingCampaignLandingResponse(campaignId, locales);
    }

    @Transactional
    public AdminPricingCampaignLandingResponse putLanding(UUID campaignId, List<AdminPricingCampaignLandingLocaleDto> locales) {
        find(campaignId);
        if (locales == null || locales.isEmpty()) throw new BadRequestException("error.campaign_landing_empty");
        for (AdminPricingCampaignLandingLocaleDto dto : locales) {
            String locale = normalizeLandingLocale(dto.locale());
            PricingCampaignLandingI18n row = landingRepository.findByCampaignIdAndLocale(campaignId, locale)
                    .orElseGet(PricingCampaignLandingI18n::new);
            row.setCampaignId(campaignId);
            row.setLocale(locale);
            row.setTitle(dto.title());
            row.setHeadline(dto.headline());
            row.setSubtitle(dto.subtitle());
            row.setOptionLabelTemplate(dto.optionLabelTemplate());
            row.setCtaTitle(dto.ctaTitle());
            row.setTermsJson(writeTerms(dto.terms()));
            landingRepository.save(row);
        }
        return getLanding(campaignId);
    }

    private PricingCampaign find(UUID id) {
        return repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("error.campaign_not_found"));
    }

    private void apply(PricingCampaign c, AdminPricingCampaignRequest r) {
        if (!r.endsAt().isAfter(r.startsAt())) throw new BadRequestException("error.campaign_invalid_window");
        boolean priceDerived = PricingCampaignService.isPriceDerivedCampaign(r.code(), r.type());
        if (!priceDerived) validateTiers(r);
        c.setCode(r.code());
        if (r.type() != null && !r.type().isBlank()) c.setType(r.type().trim());
        // SCRUM-324: the Yeni il 2027 campaign is created with the legacy BLACK_FRIDAY type;
        // its price-derived logic is still recognized via the code.
        if (PricingCampaignService.isYeniIlCampaignCode(r.code())) {
            c.setType("BLACK_FRIDAY");
        }
        // SCRUM-324: the Yeni il 2027 campaign always uses its canonical window.
        if (PricingCampaignService.isYeniIlCampaignCode(r.code())) {
            c.setStartsAt(PricingCampaignService.YENI_IL_2027_START);
            c.setEndsAt(PricingCampaignService.YENI_IL_2027_END);
        } else {
            c.setStartsAt(r.startsAt());
            c.setEndsAt(r.endsAt());
        }
        // Price-derived campaigns derive tiers/maxPercent from plan options; never persist stale tiers.
        c.setMaxPercent(priceDerived ? 0 : r.maxPercent());
        setCopy(r.name(), c::setNameAz, c::setNameRu, c::setNameEn);
        setCopy(r.bannerTitle(), c::setBannerTitleAz, c::setBannerTitleRu, c::setBannerTitleEn);
        c.setBannerImageUrl(blankToNull(r.bannerImageUrl()));
        c.setBannerImageUrlDark(blankToNull(r.bannerImageUrlDark()));
        c.setStoryImageUrl(blankToNull(r.storyImageUrl()));
        if (r.bannerImageUrls() != null) {
            c.setBannerImageUrlAz(blankToNull(r.bannerImageUrls().az()));
            c.setBannerImageUrlRu(blankToNull(r.bannerImageUrls().ru()));
            c.setBannerImageUrlEn(blankToNull(r.bannerImageUrls().en()));
        }
        if (r.storyImageUrls() != null) {
            c.setStoryImageUrlAz(blankToNull(r.storyImageUrls().az()));
            c.setStoryImageUrlRu(blankToNull(r.storyImageUrls().ru()));
            c.setStoryImageUrlEn(blankToNull(r.storyImageUrls().en()));
        }
        setCopy(r.pushTitle(), c::setPushTitleAz, c::setPushTitleRu, c::setPushTitleEn);
        setCopy(r.pushBody(), c::setPushBodyAz, c::setPushBodyRu, c::setPushBodyEn);
        setCopy(r.pushLast12hTitle(), c::setPushLast12hTitleAz, c::setPushLast12hTitleRu, c::setPushLast12hTitleEn);
        setCopy(r.pushLast12hBody(), c::setPushLast12hBodyAz, c::setPushLast12hBodyRu, c::setPushLast12hBodyEn);
        // orphanRemoval handles the old tiers; clear+add keeps the managed collection instance.
        c.getDiscounts().clear();
        if (!priceDerived) {
            r.discounts().forEach(d -> {
                PricingCampaignDiscount e = new PricingCampaignDiscount();
                e.setCampaign(c);
                e.setMonths(d.months());
                e.setPercent(d.percent());
                e.setPackageId(d.packageId());
                c.getDiscounts().add(e);
            });
        }
    }

    /** Two overlapping ACTIVE campaigns would make "which discount applies" ambiguous. */
    private void validateNoOverlap(PricingCampaign c) {
        repository.findByStatus(PricingCampaignStatus.ACTIVE).stream()
                .filter(o -> !o.getId().equals(c.getId()))
                .filter(o -> o.getStartsAt() != null && o.getEndsAt() != null
                        && c.getStartsAt() != null && c.getEndsAt() != null)
                .filter(o -> o.getStartsAt().isBefore(c.getEndsAt()) && c.getStartsAt().isBefore(o.getEndsAt()))
                .findAny()
                .ifPresent(o -> { throw new ConflictException("error.campaign_window_overlap"); });
    }

    private static void validateTiers(AdminPricingCampaignRequest r) {
        boolean bad = r.discounts() == null || r.discounts().isEmpty()
                || r.maxPercent() == null || r.maxPercent() < 1 || r.maxPercent() > 100;
        if (!bad) {
            java.util.Set<String> keys = new java.util.HashSet<>();
            for (PricingDiscountDto d : r.discounts()) {
                if (d == null || d.months() == null || d.months() < 2 || d.percent() == null
                        || d.percent().signum() < 0 || d.percent().compareTo(BigDecimal.valueOf(r.maxPercent())) > 0) {
                    bad = true;
                    break;
                }
                String key = d.months() + ":" + (d.packageId() == null ? "all" : d.packageId());
                if (!keys.add(key)) {
                    bad = true;
                    break;
                }
            }
        }
        if (bad) throw new BadRequestException("error.campaign_invalid_discounts");
    }

    private static void setCopy(Localized l, java.util.function.Consumer<String> az,
                                java.util.function.Consumer<String> ru, java.util.function.Consumer<String> en) {
        if (l == null) return;
        az.accept(l.az());
        ru.accept(l.ru());
        en.accept(l.en());
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private AdminPricingCampaignResponse toResponse(PricingCampaign c) {
        List<PricingDiscountDto> discounts = campaignService.resolveDiscounts(c);
        Integer maxPercent = campaignService.resolveMaxPercent(c, discounts);
        return new AdminPricingCampaignResponse(c.getId(), c.getCode(), c.getType(), c.getStatus().name(),
                c.getStartsAt(), c.getEndsAt(), maxPercent,
                discounts,
                new Localized(c.getNameAz(), c.getNameRu(), c.getNameEn()),
                new Localized(c.getBannerTitleAz(), c.getBannerTitleRu(), c.getBannerTitleEn()),
                c.getBannerImageUrl(), c.getBannerImageUrlDark(), c.getStoryImageUrl(),
                new Localized(c.getBannerImageUrlAz(), c.getBannerImageUrlRu(), c.getBannerImageUrlEn()),
                new Localized(c.getStoryImageUrlAz(), c.getStoryImageUrlRu(), c.getStoryImageUrlEn()),
                new Localized(c.getPushTitleAz(), c.getPushTitleRu(), c.getPushTitleEn()),
                new Localized(c.getPushBodyAz(), c.getPushBodyRu(), c.getPushBodyEn()),
                new Localized(c.getPushLast12hTitleAz(), c.getPushLast12hTitleRu(), c.getPushLast12hTitleEn()),
                new Localized(c.getPushLast12hBodyAz(), c.getPushLast12hBodyRu(), c.getPushLast12hBodyEn()),
                c.getCreatedAt(), c.getUpdatedAt());
    }

    private AdminPricingCampaignLandingLocaleDto toLandingLocale(PricingCampaignLandingI18n row) {
        return new AdminPricingCampaignLandingLocaleDto(
                row.getLocale(),
                row.getTitle(),
                row.getHeadline(),
                row.getSubtitle(),
                row.getOptionLabelTemplate(),
                row.getCtaTitle(),
                readTerms(row.getTermsJson()));
    }

    private List<String> readTerms(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private String writeTerms(List<String> terms) {
        List<String> safe = terms == null ? List.of() : new ArrayList<>(terms);
        try {
            return objectMapper.writeValueAsString(safe);
        } catch (JsonProcessingException e) {
            throw new BadRequestException("error.campaign_landing_terms_invalid");
        }
    }

    private static String normalizeLandingLocale(String locale) {
        if (locale == null) throw new BadRequestException("error.campaign_landing_locale");
        String normalized = locale.trim().toLowerCase(Locale.ROOT);
        if (!LANDING_LOCALES.contains(normalized)) throw new BadRequestException("error.campaign_landing_locale");
        return normalized;
    }
}
