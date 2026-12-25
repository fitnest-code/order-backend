package az.fitnest.order.pricingcampaign.controller;

import az.fitnest.order.pricingcampaign.dto.*;
import az.fitnest.order.pricingcampaign.service.PricingCheckoutService;
import az.fitnest.order.util.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v2/checkout")
@RequiredArgsConstructor
@Tag(name = "Checkout v2 (Pricing Campaign)", description = "Campaign-aware checkout preview/create (Epoint).")
public class CheckoutControllerV2 {

    private final PricingCheckoutService service;

    @PostMapping("/preview")
    @Operation(summary = "Campaign price preview")
    public CheckoutPreviewResponseV2 preview(@Valid @RequestBody CheckoutPreviewRequestV2 request) {
        return service.preview(UserContext.getCurrentUserId(), request);
    }

    @PostMapping
    @Operation(summary = "Create order + start payment")
    public CheckoutCreateResponseV2 create(@Valid @RequestBody CheckoutCreateRequestV2 request) {
        return service.create(UserContext.getCurrentUserId(), request);
    }
}
