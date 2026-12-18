package az.fitnest.order.service.impl;

import az.fitnest.order.exception.BadRequestException;
import az.fitnest.order.model.entity.SubscriptionPackage;
import az.fitnest.order.repository.SubscriptionPackageRepository;
import az.fitnest.order.service.TranslationService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Tier order is read from plan names, so a plan name must name a tier no other plan has. */
class SubscriptionPackageAdminServiceTierTest {

    private final SubscriptionPackageRepository repository = mock(SubscriptionPackageRepository.class);
    private final SubscriptionPackageAdminService service =
            new SubscriptionPackageAdminService(repository, mock(TranslationService.class));

    private static SubscriptionPackage plan(long id, String name) {
        SubscriptionPackage p = new SubscriptionPackage();
        p.setId(id);
        p.setName(name);
        return p;
    }

    @Test
    void aSecondPlanOfTheSameTierIsRefusedInAnyLanguageOrCase() {
        when(repository.findAll()).thenReturn(List.of(plan(3, "Gold")));

        for (String name : List.of("Gold", "GOLD", "Золото", "Qızıl")) {
            assertThrows(BadRequestException.class, () -> service.createPackage(name, null, null, null));
        }
        verify(repository, never()).save(any());
    }

    @Test
    void aNameThatIsNoTierIsRefused() {
        assertThrows(BadRequestException.class, () -> service.createPackage("Diamond", null, null, null));
    }

    @Test
    void aFreeTierIsAccepted() {
        when(repository.findAll()).thenReturn(List.of(plan(3, "Gold")));

        service.createPackage("ПЛАТИНА", null, null, null);

        verify(repository).save(any());
    }
}
