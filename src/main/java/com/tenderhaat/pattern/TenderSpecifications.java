package com.tenderhaat.pattern;

import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Composable Spring Data JPA Specifications for Tender visibility, buyer ownership,
 * and search filters.
 */
public final class TenderSpecifications {

    public static final List<TenderStatus> PUBLIC_VISIBLE_STATUSES = List.of(
        TenderStatus.PUBLISHED,
        TenderStatus.CLOSED,
        TenderStatus.AWARDED
    );

    private TenderSpecifications() {}

    public static Specification<Tender> publicVisible() {
        return (root, query, cb) -> root.get("status").in(PUBLIC_VISIBLE_STATUSES);
    }

    public static Specification<Tender> hasStatus(TenderStatus status) {
        if (status == null) {
            return null;
        }
        return (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    public static Specification<Tender> hasPublicBrowseStatus(TenderStatus status) {
        if (status == null) {
            return null;
        }
        if (!PUBLIC_VISIBLE_STATUSES.contains(status)) {
            return (root, query, cb) -> cb.disjunction();
        }
        return hasStatus(status);
    }

    public static Specification<Tender> ownedByBuyerOrg(Long buyerOrgId) {
        if (buyerOrgId == null) {
            return (root, query, cb) -> cb.disjunction();
        }
        return (root, query, cb) -> cb.equal(root.get("buyerOrg").get("id"), buyerOrgId);
    }

    public static Specification<Tender> searchText(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String escaped = keyword.trim().toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
        String pattern = "%" + escaped + "%";
        return (root, query, cb) -> cb.or(
            cb.like(cb.lower(root.get("title")), pattern, '\\'),
            cb.like(cb.lower(root.get("description")), pattern, '\\'),
            cb.like(cb.lower(root.get("tenderCode")), pattern, '\\')
        );
    }

    public static Specification<Tender> budgetMin(BigDecimal minBudget) {
        if (minBudget == null) {
            return null;
        }
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("estimatedBudget"), minBudget);
    }

    public static Specification<Tender> budgetMax(BigDecimal maxBudget) {
        if (maxBudget == null) {
            return null;
        }
        return (root, query, cb) -> cb.lessThanOrEqualTo(root.get("estimatedBudget"), maxBudget);
    }

    public static Specification<Tender> openForBidding(Instant now) {
        if (now == null) {
            return null;
        }
        return (root, query, cb) -> cb.and(
            cb.equal(root.get("status"), TenderStatus.PUBLISHED),
            cb.greaterThan(root.get("submissionDeadline"), now)
        );
    }

    public static Specification<Tender> buildPublicBrowseSpec(
        TenderStatus status,
        String keyword,
        BigDecimal minBudget,
        BigDecimal maxBudget,
        boolean openOnly,
        Instant now
    ) {
        Specification<Tender> spec = publicVisible();
        if (status != null) {
            spec = spec.and(hasPublicBrowseStatus(status));
        }
        if (keyword != null && !keyword.isBlank()) {
            spec = spec.and(searchText(keyword));
        }
        if (minBudget != null) {
            spec = spec.and(budgetMin(minBudget));
        }
        if (maxBudget != null) {
            spec = spec.and(budgetMax(maxBudget));
        }
        if (openOnly && now != null) {
            spec = spec.and(openForBidding(now));
        }
        return spec;
    }

    public static Specification<Tender> buildBuyerOwnSpec(Long buyerOrgId, TenderStatus status, String keyword) {
        Specification<Tender> spec = ownedByBuyerOrg(buyerOrgId);
        if (status != null) {
            spec = spec.and(hasStatus(status));
        }
        if (keyword != null && !keyword.isBlank()) {
            spec = spec.and(searchText(keyword));
        }
        return spec;
    }
}
