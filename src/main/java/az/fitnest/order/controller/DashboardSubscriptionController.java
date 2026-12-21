package az.fitnest.order.controller;

import az.fitnest.order.dto.dashboard.DashboardCampaignName;
import az.fitnest.order.dto.dashboard.DashboardHomeGymCountItem;
import az.fitnest.order.dto.dashboard.DashboardPlanOption;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionRecord;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionStartItem;
import az.fitnest.order.dto.dashboard.DashboardSubscriptionSummaryResponse;
import az.fitnest.order.service.dashboard.DashboardSubscriptionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Parallel dashboard subscription APIs. Leaves {@link SubscriptionReportController} unchanged.
 */
@RestController
@RequestMapping("/api/v1/admin/dashboard")
@RequiredArgsConstructor
@Tag(name = "Dashboard Subscriptions", description = "Admin dashboard subscription cards, lists, export")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN', 'OWNER')")
public class DashboardSubscriptionController {

    private final DashboardSubscriptionService dashboardSubscriptionService;

    @Operation(summary = "Subscription summary + package cards")
    @GetMapping("/subscriptions/summary")
    public ResponseEntity<DashboardSubscriptionSummaryResponse> summary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "") Set<Long> excludedUserIds) {
        return ResponseEntity.ok(dashboardSubscriptionService.getSummary(dateFrom, dateTo, excludedUserIds));
    }

    @Operation(summary = "The subscription every customer has right now, for the lists user-backend builds")
    @GetMapping("/subscriptions/active-records")
    public List<DashboardSubscriptionRecord> activeRecords(@RequestParam(defaultValue = "") Set<Long> excludedUserIds) {
        return dashboardSubscriptionService.activeRecords(excludedUserIds);
    }

    @Operation(summary = "All subscriptions of the given customers; POST because the list of ids can be long")
    @PostMapping("/subscriptions/records/of-users")
    public List<DashboardSubscriptionRecord> recordsOf(@RequestBody List<Long> userIds) {
        return dashboardSubscriptionService.recordsOf(userIds);
    }

    @Operation(summary = "Plan name and months per option id")
    @GetMapping("/subscriptions/plan-options")
    public List<DashboardPlanOption> planOptions() {
        return dashboardSubscriptionService.planOptions();
    }

    @Operation(summary = "Pricing campaign name per id, for the payments list")
    @GetMapping("/pricing-campaigns/names")
    public List<DashboardCampaignName> campaignNames() {
        return dashboardSubscriptionService.campaignNames();
    }

    @Operation(summary = "Bulk purchase dates for dashboard customers")
    @GetMapping("/subscriptions/purchase-dates")
    public ResponseEntity<List<DashboardSubscriptionStartItem>> purchaseDates(
            @RequestParam List<Long> userIds) {
        return ResponseEntity.ok(dashboardSubscriptionService.purchaseDates(userIds));
    }

    @Operation(summary = "Active home-gym selection counts by gym")
    @GetMapping("/home-gym-counts")
    public ResponseEntity<List<DashboardHomeGymCountItem>> homeGymCounts(
            @RequestParam(defaultValue = "") Set<Long> excludedUserIds) {
        return ResponseEntity.ok(dashboardSubscriptionService.homeGymCounts(excludedUserIds));
    }
}
