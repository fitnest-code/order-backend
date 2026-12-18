package az.fitnest.order.controller.promo;

import az.fitnest.order.dto.promo.*;
import az.fitnest.order.exception.BadRequestException;
import az.fitnest.order.exception.ForbiddenException;
import az.fitnest.order.service.promo.PromoAuditLogService;
import az.fitnest.order.service.promo.PromoCampaignService;
import az.fitnest.order.service.promo.PromoGrantBackfillService;
import az.fitnest.order.service.promo.PromoGrantService;
import az.fitnest.order.service.promo.PromoNumbersQueryService;
import az.fitnest.order.service.promo.PromoPartnerService;
import az.fitnest.order.model.entity.promo.PromoGrant;
import az.fitnest.order.model.entity.promo.PromoPopupStatus;
import az.fitnest.order.util.UserContext;import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@Slf4j
@RequestMapping("/api/v1/admin/promo-campaigns")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Promo Campaigns (Admin)", description = "Promo code campaign management (admin panel)")
public class PromoCampaignAdminController {

    private final PromoCampaignService campaignService;
    private final PromoPartnerService partnerService;
    private final PromoNumbersQueryService numbersQueryService;
    private final PromoAuditLogService auditLogService;
    private final PromoGrantService grantService;
    private final PromoGrantBackfillService backfillService;

    @GetMapping("/summary")
    @Operation(summary = "KPI summary for A1 campaign list")
    public ResponseEntity<AdminPromoCampaignSummaryResponse> getSummary() {
        return ResponseEntity.ok(campaignService.getSummary());
    }

    @GetMapping
    @Operation(summary = "List campaigns with filters")
    public ResponseEntity<Page<AdminPromoCampaignListItemResponse>> list(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) List<String> statuses,
            @RequestParam(required = false) UUID partnerId,
            @RequestParam(required = false) OffsetDateTime from,
            @RequestParam(required = false) OffsetDateTime to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(campaignService.list(search, statuses, partnerId, from, to, page, size));
    }

    @GetMapping("/code-availability")
    @Operation(summary = "Check code uniqueness")
    public ResponseEntity<AdminPromoCodeAvailabilityResponse> checkCode(@RequestParam String code) {
        return ResponseEntity.ok(campaignService.checkCodeAvailability(code));
    }

    @PostMapping
    @Operation(summary = "Create draft campaign")
    public ResponseEntity<AdminPromoCampaignResponse> create(@Valid @RequestBody AdminPromoCampaignRequest request) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.create(request, adminId));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Campaign detail")
    public ResponseEntity<AdminPromoCampaignResponse> detail(@PathVariable UUID id) {
        return ResponseEntity.ok(campaignService.getDetail(id));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Partial update")
    public ResponseEntity<AdminPromoCampaignResponse> patch(@PathVariable UUID id, @RequestBody Map<String, Object> updates) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.patch(id, updates, adminId));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete draft only")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        Long adminId = UserContext.getCurrentUserId();
        campaignService.delete(id, adminId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/duplicate")
    @Operation(summary = "Duplicate campaign to new draft")
    public ResponseEntity<AdminPromoCampaignResponse> duplicate(@PathVariable UUID id) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.duplicate(id, adminId));
    }

    @PostMapping("/{id}/grants")
    @Operation(summary = "Manually create a grant (support/testing, audit-logged)")
    public ResponseEntity<Map<String, Object>> createGrant(@PathVariable UUID id,
                                                          @RequestBody Map<String, Object> body) {
        Long adminId = UserContext.getCurrentUserId();
        Object userIdRaw = body.get("userId");
        Long userId = userIdRaw instanceof Number n ? n.longValue()
                : (userIdRaw != null ? Long.parseLong(userIdRaw.toString()) : null);
        String phone = body.get("phone") != null ? body.get("phone").toString() : null;
        var grant = grantService.createGrantForAdmin(id, userId, phone);
        auditLogService.log(adminId, "GRANT_CREATE", "PROMO_GRANT", grant.getId(),
                null, Map.of("campaignId", id.toString(), "userId", userId), null, null);
        return ResponseEntity.ok(Map.of(
                "grantId", grant.getId(),
                "campaignId", grant.getCampaignId(),
                "userId", grant.getUserId(),
                "status", grant.getStatus().name(),
                "popupStatus", grant.getPopupStatus().name()));
    }

    @PostMapping("/{id}/backfill")
    @Operation(summary = "Create grants for existing users matching the campaign prefixes")
    public ResponseEntity<PromoGrantBackfillService.BackfillResult> backfill(@PathVariable UUID id) {
        Long adminId = UserContext.getCurrentUserId();
        PromoGrantBackfillService.BackfillResult result = backfillService.backfill(id);
        auditLogService.log(adminId, "GRANT_BACKFILL", "PROMO_CAMPAIGN", id, null,
                Map.of("status", result.status(),
                        "scanned", result.scanned(),
                        "created", result.created(),
                        "skipped", result.skipped()), null, null);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{id}/publish-check")
    @Operation(summary = "Publish blockers")
    public ResponseEntity<AdminPromoCampaignPublishCheckResponse> publishCheck(@PathVariable UUID id) {
        return ResponseEntity.ok(campaignService.publishCheck(id));
    }

    @PostMapping("/{id}/publish")
    @Operation(summary = "Publish or schedule")
    public ResponseEntity<AdminPromoCampaignResponse> publish(@PathVariable UUID id,
                                                              @RequestParam(required = false, defaultValue = "false") Boolean schedule) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.publish(id, schedule, adminId));
    }

    @PostMapping("/{id}/unschedule")
    @Operation(summary = "Back to draft")
    public ResponseEntity<AdminPromoCampaignResponse> unschedule(@PathVariable UUID id) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.unschedule(id, adminId));
    }

    @PostMapping("/{id}/pause")
    @Operation(summary = "Pause campaign")
    public ResponseEntity<AdminPromoCampaignResponse> pause(@PathVariable UUID id) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.pause(id, adminId));
    }

    @PostMapping("/{id}/resume")
    @Operation(summary = "Resume campaign")
    public ResponseEntity<AdminPromoCampaignResponse> resume(@PathVariable UUID id) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.resume(id, adminId));
    }

    @PostMapping("/{id}/end")
    @Operation(summary = "End campaign")
    public ResponseEntity<AdminPromoCampaignResponse> end(@PathVariable UUID id) {
        Long adminId = UserContext.getCurrentUserId();
        return ResponseEntity.ok(campaignService.end(id, adminId));
    }

    @GetMapping("/{id}/stats")
    @Operation(summary = "Campaign KPIs and funnel")
    public ResponseEntity<AdminPromoCampaignStatsResponse> stats(@PathVariable UUID id) {
        return ResponseEntity.ok(campaignService.getStats(id));
    }

    @GetMapping("/{id}/numbers")
    @Operation(summary = "Paginated numbers (masked; reveal needs PROMO_PII_VIEW)")
    public ResponseEntity<AdminPromoCampaignNumbersResponse> numbers(@PathVariable UUID id,
                                                                     @RequestParam(required = false) String phone,
                                                                     @RequestParam(required = false) String status,
                                                                     @RequestParam(defaultValue = "0") int page,
                                                                     @RequestParam(defaultValue = "50") int size,
                                                                     @RequestParam(defaultValue = "false") boolean reveal) {
        return ResponseEntity.ok(numbersQueryService.numbers(id, phone, status, page, size, reveal));
    }

    @GetMapping("/{id}/numbers/{phoneHash}/reveal")
    @Operation(summary = "Reveal full phone (PROMO_PII_VIEW, logged)")
    public ResponseEntity<Map<String, String>> revealNumber(@PathVariable UUID id,
                                                            @PathVariable String phoneHash) {
        return ResponseEntity.ok(Map.of("phone", numbersQueryService.revealPhone(id, phoneHash)));
    }

    @GetMapping("/{id}/export")
    @Operation(summary = "Export campaign CSV (masked phones unless PROMO_PII_VIEW)")
    public ResponseEntity<String> exportCsv(@PathVariable UUID id,
                                            @RequestParam(defaultValue = "false") boolean reveal) {
        if (reveal && !UserContext.hasAuthority("PROMO_PII_VIEW")) {
            throw new ForbiddenException("error.forbidden");
        }
        List<PromoGrant> grants = campaignService.exportGrants(id);
        StringBuilder sb = new StringBuilder("status,phone_hash,registered,saw_popup,redeemed_at\n");
        for (var g : grants) {
            sb.append(g.getStatus()).append(',')
                    .append(g.getPhoneHash()).append(',')
                    .append(true).append(',')
                    .append(g.getPopupStatus() == PromoPopupStatus.SEEN).append(',')
                    .append(g.getRedeemedAt() != null ? g.getRedeemedAt().toString() : "")
                    .append('\n');
        }
        auditLogService.log(UserContext.getCurrentUserId(), "EXPORT", "PROMO_CAMPAIGN", id,
                null, Map.of("rows", grants.size(), "reveal", reveal), null, null);
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=promo_campaign_export_" + id + ".csv")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(sb.toString());
    }

    @GetMapping("/{id}/export-json")
    @Operation(summary = "Export campaign numbers (masked by default)")
    public ResponseEntity<List<AdminPromoCampaignNumberItemResponse>> export(@PathVariable UUID id) {
        return ResponseEntity.ok(campaignService.exportNumbers(id));
    }
}
