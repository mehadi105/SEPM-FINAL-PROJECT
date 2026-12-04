package com.tenderhaat.dto;

import com.tenderhaat.domain.model.DecisionType;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.dto.EvaluationDtos.DerivedEvaluationStage;
import com.tenderhaat.pattern.ScoringAlgorithm;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class ApprovalDtos {
    private ApprovalDtos() {}

    public record RecommendRequest(
        @NotNull(message = "Tender ID is required")
        Long tenderId,

        @NotNull(message = "Recommended bid ID is required")
        Long recommendedBidId,

        ScoringAlgorithm algorithm,

        @DecimalMin(value = "0.00", message = "Technical weight must not be negative")
        @DecimalMax(value = "100.00", message = "Technical weight must not exceed 100.00")
        BigDecimal technicalWeight,

        @DecimalMin(value = "0.00", message = "Financial weight must not be negative")
        @DecimalMax(value = "100.00", message = "Financial weight must not exceed 100.00")
        BigDecimal financialWeight,

        @DecimalMin(value = "0.00", message = "Minimum technical score must not be negative")
        @DecimalMax(value = "100.00", message = "Minimum technical score must not exceed 100.00")
        BigDecimal minimumTechnicalScore,

        @Size(max = 2000, message = "Comments must not exceed 2000 characters")
        String comments
    ) {}

    public record ApproveRequest(
        @Size(max = 2000, message = "Comments must not exceed 2000 characters")
        String comments
    ) {}

    public record RejectRequest(
        DecisionType decision,

        @NotBlank(message = "Rejection or return comments are required")
        @Size(max = 2000, message = "Comments must not exceed 2000 characters")
        String comments
    ) {}

    public record RecommendationView(
        Long tenderId,
        String tenderCode,
        Long recommendedBidId,
        Long supplierOrgId,
        String supplierOrgName,
        BigDecimal bidAmount,
        ScoringAlgorithm algorithm,
        BigDecimal compositeScore,
        String comments,
        String recommendedBy,
        Instant recommendedAt
    ) {}

    public record ApprovalDecisionView(
        Long id,
        Long tenderId,
        Long approverId,
        String approverName,
        DecisionType decision,
        String comments,
        Instant decidedAt
    ) {}

    public record AwardResponse(
        Long id,
        Long tenderId,
        String tenderCode,
        String tenderTitle,
        Long buyerOrgId,
        String buyerOrgName,
        Long winningBidId,
        Long supplierOrgId,
        String supplierOrgName,
        BigDecimal awardAmount,
        Long awardedById,
        String awardedByName,
        Instant awardedAt
    ) {}

    public record ApprovalOutcomeResponse(
        ApprovalDecisionView decision,
        AwardResponse award,
        TenderStatus tenderStatus,
        DerivedEvaluationStage progressStage
    ) {}

    public record PendingApprovalSummary(
        Long tenderId,
        String tenderCode,
        String tenderTitle,
        Long recommendedBidId,
        String supplierOrgName,
        BigDecimal bidAmount,
        ScoringAlgorithm algorithm,
        BigDecimal compositeScore,
        String comments,
        Instant recommendedAt
    ) {}

    public record ApprovalStatusResponse(
        Long tenderId,
        String tenderCode,
        TenderStatus tenderStatus,
        DerivedEvaluationStage progressStage,
        RecommendationView activeRecommendation,
        List<ApprovalDecisionView> decisions,
        AwardResponse award
    ) {}

    public record AuditEventView(
        Long id,
        String action,
        String entityType,
        String entityId,
        String actorName,
        String details,
        Instant createdAt
    ) {}
}
