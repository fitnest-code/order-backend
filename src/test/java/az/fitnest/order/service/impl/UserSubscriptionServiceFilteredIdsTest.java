package az.fitnest.order.service.impl;

import az.fitnest.order.grpc.GetFilteredUserIdsRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserSubscriptionServiceFilteredIdsTest {

    @Mock
    private EntityManager entityManager;
    @Mock
    private TypedQuery<Long> typedQuery;

    @InjectMocks
    private UserSubscriptionService service;

    @Test
    void finishedFilter_excludesUsersWithActiveOrFrozenSubscription() {
        when(entityManager.createQuery(anyString(), eq(Long.class))).thenReturn(typedQuery);
        when(typedQuery.getResultList()).thenReturn(List.of(11L));

        service.getFilteredUserIds(GetFilteredUserIdsRequest.newBuilder()
                .setSubscriptionStatus("FINISHED")
                .build());

        ArgumentCaptor<String> jpql = ArgumentCaptor.forClass(String.class);
        verify(entityManager).createQuery(jpql.capture(), eq(Long.class));
        String sql = jpql.getValue();
        assertTrue(sql.contains("FINISHED"), sql);
        assertTrue(sql.contains("NOT EXISTS"), sql);
        assertTrue(sql.contains("ACTIVE"), sql);
        assertTrue(sql.contains("FROZEN"), sql);
        // Lapsed ACTIVE rows (expiry job not run yet) count as ended; only current ones exclude.
        assertTrue(sql.contains("s.status = 'ACTIVE' AND s.endAt IS NOT NULL AND s.endAt <= :now"), sql);
        assertTrue(sql.contains("s2.endAt IS NULL OR s2.endAt > :now"), sql);
        verify(typedQuery).setParameter(eq("now"), any(java.time.LocalDateTime.class));
    }

    private String jpqlFor(GetFilteredUserIdsRequest request) {
        when(entityManager.createQuery(anyString(), eq(Long.class))).thenReturn(typedQuery);
        when(typedQuery.getResultList()).thenReturn(List.of());
        service.getFilteredUserIds(request);
        ArgumentCaptor<String> jpql = ArgumentCaptor.forClass(String.class);
        verify(entityManager).createQuery(jpql.capture(), eq(Long.class));
        return jpql.getValue();
    }

    @Test
    void packageOrDurationAlone_showsOnlyCurrentSubscriptions() {
        String sql = jpqlFor(GetFilteredUserIdsRequest.newBuilder().setPackageId(1).setDurationMonths(3).build());
        assertTrue(sql.contains("(s.status = 'ACTIVE' AND s.startAt <= :now AND (s.endAt IS NULL OR s.endAt > :now)) OR s.status = 'FROZEN'"), sql);
        verify(typedQuery).setParameter(eq("now"), any(java.time.LocalDateTime.class));
    }

    @Test
    void packageWithFinishedStatus_stillShowsEndedOnes() {
        String sql = jpqlFor(GetFilteredUserIdsRequest.newBuilder().setPackageId(1).setSubscriptionStatus("FINISHED").build());
        assertTrue(sql.contains("s.status IN ('FINISHED', 'EXPIRED', 'CANCELLED')"), sql);
        assertTrue(!sql.contains("OR s.status = 'FROZEN')"), sql);
    }
}
