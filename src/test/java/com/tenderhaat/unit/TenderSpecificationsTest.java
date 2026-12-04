package com.tenderhaat.unit;

import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.pattern.TenderSpecifications;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenderSpecificationsTest {

    @Mock
    private Root<Tender> root;

    @Mock
    private CriteriaQuery<?> query;

    @Mock
    private CriteriaBuilder cb;

    @Test
    @SuppressWarnings("unchecked")
    void publicVisibleFiltersToPublishedClosedAwardedOnly() {
        Path<Object> statusPath = mock(Path.class);
        Predicate inPredicate = mock(Predicate.class);
        when(root.get("status")).thenReturn(statusPath);
        when(statusPath.in(TenderSpecifications.PUBLIC_VISIBLE_STATUSES)).thenReturn(inPredicate);

        Predicate result = TenderSpecifications.publicVisible().toPredicate(root, query, cb);

        assertNotNull(result);
        verify(statusPath).in(TenderSpecifications.PUBLIC_VISIBLE_STATUSES);
    }

    @Test
    void publicBrowseStatusRejectsDraftAndCancelledWithDisjunction() {
        Predicate falsePredicate = mock(Predicate.class);
        when(cb.disjunction()).thenReturn(falsePredicate);

        TenderSpecifications.hasPublicBrowseStatus(TenderStatus.DRAFT).toPredicate(root, query, cb);
        TenderSpecifications.hasPublicBrowseStatus(TenderStatus.CANCELLED).toPredicate(root, query, cb);

        verify(cb, org.mockito.Mockito.times(2)).disjunction();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void searchTextEscapesWildcardsAndMatchesTitleDescriptionOrCode() {
        Path titlePath = mock(Path.class);
        Path descPath = mock(Path.class);
        Path codePath = mock(Path.class);
        Expression lowerTitle = mock(Expression.class);
        Expression lowerDesc = mock(Expression.class);
        Expression lowerCode = mock(Expression.class);
        Predicate p1 = mock(Predicate.class);
        Predicate p2 = mock(Predicate.class);
        Predicate p3 = mock(Predicate.class);
        Predicate orPred = mock(Predicate.class);

        when(root.get("title")).thenReturn(titlePath);
        when(root.get("description")).thenReturn(descPath);
        when(root.get("tenderCode")).thenReturn(codePath);
        when(cb.lower(titlePath)).thenReturn(lowerTitle);
        when(cb.lower(descPath)).thenReturn(lowerDesc);
        when(cb.lower(codePath)).thenReturn(lowerCode);
        when(cb.like(eq(lowerTitle), eq("%100\\%\\_pc%"), eq('\\'))).thenReturn(p1);
        when(cb.like(eq(lowerDesc), eq("%100\\%\\_pc%"), eq('\\'))).thenReturn(p2);
        when(cb.like(eq(lowerCode), eq("%100\\%\\_pc%"), eq('\\'))).thenReturn(p3);
        when(cb.or(p1, p2, p3)).thenReturn(orPred);

        Predicate result = TenderSpecifications.searchText("  100%_PC ").toPredicate(root, query, cb);

        assertNotNull(result);
        verify(cb).like(eq(lowerTitle), eq("%100\\%\\_pc%"), eq('\\'));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void buildPublicBrowseSpecComposesFilters() {
        Path statusPath = mock(Path.class);
        Path budgetPath = mock(Path.class);
        Path deadlinePath = mock(Path.class);
        Predicate pred = mock(Predicate.class);

        when(root.get("status")).thenReturn(statusPath);
        when(root.get("estimatedBudget")).thenReturn(budgetPath);
        when(root.get("submissionDeadline")).thenReturn(deadlinePath);
        when(statusPath.in(TenderSpecifications.PUBLIC_VISIBLE_STATUSES)).thenReturn(pred);
        when(cb.equal(statusPath, TenderStatus.PUBLISHED)).thenReturn(pred);
        when(cb.greaterThanOrEqualTo(eq(budgetPath), any(BigDecimal.class))).thenReturn(pred);
        when(cb.lessThanOrEqualTo(eq(budgetPath), any(BigDecimal.class))).thenReturn(pred);
        when(cb.greaterThan(eq(deadlinePath), any(Instant.class))).thenReturn(pred);
        when(cb.and(any(Predicate.class), any(Predicate.class))).thenReturn(pred);

        Specification<Tender> spec = TenderSpecifications.buildPublicBrowseSpec(
            TenderStatus.PUBLISHED,
            null,
            new BigDecimal("1000.00"),
            new BigDecimal("5000.00"),
            true,
            Instant.parse("2026-12-04T10:00:00Z")
        );

        assertNotNull(spec.toPredicate(root, query, cb));
    }
}
