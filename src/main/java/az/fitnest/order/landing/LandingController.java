package az.fitnest.order.landing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
@RequestMapping("/landing/v1")
@RequiredArgsConstructor
@Tag(name = "Landing v1", description = "Plans and prices for the website. lang = az | en | ru.")
class LandingController {

    private static final CacheControl ONE_MINUTE =
            CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic().staleWhileRevalidate(Duration.ofMinutes(1));

    private final LandingCache cache;
    private final LandingPackageLoader loader;

    @GetMapping("/packages")
    @Operation(summary = "Plans that can be bought, cheapest first")
    ResponseEntity<LandingPackages> packages(@RequestParam(defaultValue = "az") String lang) {
        LandingLanguage language = LandingLanguage.from(lang);
        return ResponseEntity.ok().cacheControl(ONE_MINUTE)
                .body(cache.get("packages-" + language, () -> loader.load(language)));
    }
}
