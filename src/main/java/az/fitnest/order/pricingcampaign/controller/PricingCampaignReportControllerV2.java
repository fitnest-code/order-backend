package az.fitnest.order.pricingcampaign.controller;

import az.fitnest.order.pricingcampaign.dto.CampaignReportV2Response;
import az.fitnest.order.pricingcampaign.service.PricingCampaignReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * Parallel admin report endpoint. Leaves the v1 pricing-campaign admin controller untouched.
 */
@RestController
@RequestMapping("/api/v2/admin/pricing-campaigns/by-code")
@RequiredArgsConstructor
@Tag(name = "Pricing Campaign Report V2",
        description = "Admin report by campaign code (e.g. yeni_il_2027): successful purchase count and discount total")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasRole('ADMIN')")
public class PricingCampaignReportControllerV2 {

    private final PricingCampaignReportService service;

    @Operation(summary = "Campaign purchases and total discount by campaign code",
            description = """
                    Counts successful subscription purchases and sums the campaign discount (savedAmount)
                    for orders with pricing_campaign_code = campaignCode. Bound to a subscription only after
                    payment succeeds. Dates are Baku days; omit both for the whole campaign.
                    Use campaignCode=yeni_il_2027 for the 01–31.01.2027 campaign.
                    """)
    @GetMapping("/report")
    public CampaignReportV2Response report(
            @RequestParam String campaignCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo) {
        return service.report(campaignCode, dateFrom, dateTo);
    }
}
