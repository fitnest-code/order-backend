package az.fitnest.order.security;

import az.fitnest.order.controller.promo.PromoPartnerAdminController;
import az.fitnest.order.service.promo.PromoPartnerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class AdminEndpointSecurityTest {

    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean PromoPartnerService service() { return mock(PromoPartnerService.class); }
        @Bean PromoPartnerAdminController controller(PromoPartnerService s) { return new PromoPartnerAdminController(s); }
    }

    @AfterEach
    void clear() { SecurityContextHolder.clearContext(); }

    private void login(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                1L, null, AuthorityUtils.createAuthorityList(role)));
    }

    @Test
    void userRoleIsDeniedAndAdminGetsThrough() {
        try (var ctx = new AnnotationConfigApplicationContext(Config.class)) {
            var controller = ctx.getBean(PromoPartnerAdminController.class);
            login("ROLE_USER");
            assertThrows(AccessDeniedException.class, () -> controller.list(0, 20));
            login("ROLE_ADMIN");
            assertDoesNotThrow(() -> controller.list(0, 20));
        }
    }

    /** Every controller under an admin path must be protected at class or method level. */
    @Test
    void everyAdminEndpointHasPreAuthorize() throws Exception {
        var resolver = new PathMatchingResourcePatternResolver();
        var readers = new CachingMetadataReaderFactory(resolver);
        List<String> unprotected = new ArrayList<>();
        for (var res : resolver.getResources("classpath*:az/fitnest/order/**/*.class")) {
            Class<?> c = Class.forName(readers.getMetadataReader(res).getClassMetadata().getClassName());
            if (!c.isAnnotationPresent(RestController.class)) continue;
            RequestMapping base = c.getAnnotation(RequestMapping.class);
            boolean classAdmin = base != null && String.join(",", base.value()).contains("/admin");
            boolean classSecured = c.isAnnotationPresent(PreAuthorize.class);
            for (Method m : c.getDeclaredMethods()) {
                var rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (rm == null) continue;
                boolean admin = classAdmin || String.join(",", rm.path()).contains("/admin/");
                if (admin && !classSecured && !m.isAnnotationPresent(PreAuthorize.class)) {
                    unprotected.add(c.getSimpleName() + "#" + m.getName());
                }
            }
        }
        assertTrue(unprotected.isEmpty(), "Admin endpoints without @PreAuthorize: " + unprotected);
    }
}
