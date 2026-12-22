package az.fitnest.order.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import lombok.Builder;

@Builder
public record PackageOptionEntityDto(
    Integer durationMonths,
    BigDecimal priceStandard,
    BigDecimal priceDiscounted,
    BigDecimal campaignPriceDiscounted,
    OffsetDateTime discountStartAt,
    OffsetDateTime discountEndAt,
    Boolean isActive,
    Integer entryLimit
) {}
