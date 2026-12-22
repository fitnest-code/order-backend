package az.fitnest.order.pricingcampaign.dto;

import java.util.List;

public record PackageV5Dto(Long id, String name, String currency, Integer sortOrder, List<PackageOptionV5Dto> options) {}