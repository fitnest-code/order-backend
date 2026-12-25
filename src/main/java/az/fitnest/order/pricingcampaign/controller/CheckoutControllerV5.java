package az.fitnest.order.pricingcampaign.controller;

import az.fitnest.order.pricingcampaign.dto.CheckoutCreateRequestV4;
import az.fitnest.order.pricingcampaign.dto.CheckoutCreateResponseV5;
import az.fitnest.order.pricingcampaign.dto.CheckoutPreviewRequestV2;
import az.fitnest.order.pricingcampaign.dto.CheckoutPreviewResponseV2;
import az.fitnest.order.pricingcampaign.service.PricingCheckoutService;
import az.fitnest.order.util.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * v5 checkout: frozen v4 rails plus the campaign discount snapshot in the create response.
 * v2/v3/v4 controllers and response contracts stay unchanged for old clients.
 */
@RestController
@RequestMapping("/api/v5/checkout")
@RequiredArgsConstructor
@Tag(name = "Checkout v5 (Campaign Discount Snapshot)",
        description = "Same rails as v4 (Epoint/ABB/BOB/Kapital/wallets/saved card) plus campaignCode, " +
                "discountPercent and savedAmount for the Yeni il 2027 campaign. " +
                "Discount is applied before FitCoin; the quota is checked again server-side.")
public class CheckoutControllerV5 {

    private final PricingCheckoutService service;

    @PostMapping("/preview")
    @Operation(summary = "Campaign price preview",
            description = "Preview with the campaign discount applied before FitCoin. " +
                    "Send preview.total as expectedFinalAmount to create.")
    public CheckoutPreviewResponseV2 preview(@Valid @RequestBody CheckoutPreviewRequestV2 request) {
        return service.preview(UserContext.getCurrentUserId(), request);
    }

    @PostMapping
    @Operation(summary = "Create order + start payment (v5)",
            description = """
                    Accepts the same paymentType/installmentProvider/cardId options as /api/v4/checkout.
                    Returns campaignCode, discountPercent and savedAmount alongside the payable amount.
                    For campaigns with a campaign window (Yeni il 2027), eligibility and the discount
                    window are rechecked here; 1-month plans are excluded.
                    Poll GET /api/v2/me/payments/order/{orderId} after opening payment.paymentUrl.
                    """)
    public CheckoutCreateResponseV5 create(@Valid @RequestBody CheckoutCreateRequestV4 request) {
        return service.createV5(UserContext.getCurrentUserId(), request);
    }
}
