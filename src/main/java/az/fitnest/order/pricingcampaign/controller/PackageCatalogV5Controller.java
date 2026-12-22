package az.fitnest.order.pricingcampaign.controller;

import az.fitnest.order.pricingcampaign.dto.PackageV5Dto;
import az.fitnest.order.pricingcampaign.service.PricingPackageCatalogV5Service;
import az.fitnest.order.util.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Package Catalog V5", description = "Campaign-aware plan pricing with discount window fields")
@RestController
@RequestMapping("/api/v5/subscription-packages")
@RequiredArgsConstructor
public class PackageCatalogV5Controller {

    private final PricingPackageCatalogV5Service service;

    @Operation(summary = "Get active packages with campaign pricing (v5)")
    @GetMapping
    public List<PackageV5Dto> getPackages() {
        return service.getPackages(UserContext.getCurrentUserId());
    }
}