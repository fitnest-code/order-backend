package az.fitnest.order.service.freeze;

import az.fitnest.order.util.SubscriptionTier;
import org.springframework.stereotype.Component;


/**
 * Maps subscription tier (derived from SubscriptionPackage.name) to
 * the number of freeze days a subscriber is entitled to.
 *
 * Source of truth: BRD v1.2 §5 (Tier Policy Table).
 * Do NOT add a freeze_days column to PackageOption — tier policy is the authority.
 *
 * Tier detection: case-insensitive substring match on package name.
 * If no tier matches (e.g. trial, gift), returns 0 — caller must decide
 * whether to create an entitlement (BA decision, see freeze.txt §9).
 */
@Component
public class FreezeTierPolicyProvider {

    public static final int BRONZE_DAYS = 5;
    public static final int SILVER_DAYS = 7;
    public static final int GOLD_DAYS = 10;
    public static final int PLATINUM_DAYS = 12;

    private static final String POLICY_VERSION = "v1.2";

    /**
     * Returns allowed freeze days for the given package name.
     *
     * Bronze  → 5 days
     * Silver  → 7 days
     * Gold    → 10 days
     * Platinum → 12 days
     * Unknown / trial / free → 0 days
     */
    public int getAllowedDays(String packageName) {
        if (packageName == null) return 0;
        return SubscriptionTier.fromName(packageName).map(t -> switch (t) {
            case PLATINUM -> PLATINUM_DAYS;
            case GOLD -> GOLD_DAYS;
            case SILVER -> SILVER_DAYS;
            case BRONZE -> BRONZE_DAYS;
        }).orElse(0);
    }

    /**
     * Current policy version — stored on entitlement for audit / future migrations.
     */
    public String getPolicyVersion() {
        return POLICY_VERSION;
    }

    /**
     * Returns true if the package qualifies for a freeze entitlement.
     * Used by assignSubscriptionToUser to skip trial/free plans.
     */
    public boolean qualifiesForEntitlement(String packageName) {
        return getAllowedDays(packageName) > 0;
    }
}
