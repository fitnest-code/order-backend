package az.fitnest.order.service.impl;

import org.springframework.cache.annotation.CacheEvict;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Clears every cached package list (all languages). Put it on any write that changes what they show. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@CacheEvict(value = {"subscription-packages-paged", "subscription-packages-all", "subscription-package-options",
        "subscription-package-names", "subscription-packages-public"}, allEntries = true)
public @interface EvictPackageCaches {
}
