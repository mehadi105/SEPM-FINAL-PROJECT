package com.tenderhaat.dto;

import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.pattern.ScoringAlgorithm;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class EvaluationDtos {
    private EvaluationDtos() {}

    public enum DerivedEvaluationStage {
        DRAFT,
        PUBLISHED,
        PENDING_EVALUATION,
        EVALUATING,
        PENDING_APPROVAL,
        AWARDED,
        CANCELLED
    }

    public record CreateEvaluationRequest(
        @NotNull(message = "Bid ID is required")
        Long bidId,

        @NotNull(message = "Technical score is required")
        @DecimalMin(value = "0.00", message = "Technical score must be at least 0.00")
        @DecimalMax(value = "100.00", message = "Technical score must not exceed 100.00")
        BigDecimal technicalScore,

        @NotNull(message = "Financial score is required")
        @DecimalMin(value = "0.00", message = "Financial score must be at least 0.00")
        @DecimalMax(value = "100.00", message = "Financial score must not exceed 100.00")
        BigDecimal financialScore,

        @NotNull(message = "Qualification decision is required")
        Boolean qualified,

        @Size(max = 2000, message = "Remarks must not exceed 2000 characters")
        String remarks
    ) {}

    public record UpdateEvaluationRequest(
        @NotNull(message = "Technical score is required")
        @DecimalMin(value = "0.00", message = "Technical score must be at least 0.00")
        @DecimalMax(value = "100.00", message = "Technical score must not exceed 100.00")
        BigDecimal technicalScore,

        @NotNull(message = "Financial score is required")
        @DecimalMin(value = "0.00", message = "Financial score must be at least 0.00")
        @DecimalMax(value = "100.00", message = "Financial score must not exceed 100.00")
        BigDecimal financialScore,

        @NotNull(message = "Qualification decision is required")
        Boolean qualified,

        @Size(max = 2000, message = "Remarks must not exceed 2000 characters")
        String remarks
    ) {}

    public record EvaluationResponse(
        Long id,
        Long tenderId,
        Long bidId,
        Long supplierOrgId,
        String supplierOrgName,
        Long evaluatorId,
        String evaluatorName,
        BigDecimal technicalScore,
        BigDecimal financialScore,
        BidStatus bidStatus,
        String remarks,
        Instant evaluatedAt
    ) {}

    public record RankedBidView(
        int rank,
        Long bidId,
        Long supplierOrgId,
        String supplierOrgName,
        BigDecimal bidAmount,
        BidStatus bidStatus,
        BigDecimal technicalScore,
        BigDecimal financialScore,
        BigDecimal totalScore,
        boolean eligibleForAward,
        int evaluationCount,
        Instant submittedAt
    ) {}

    public record TenderRankingResponse(
        Long tenderId,
        String tenderCode,
        TenderStatus tenderStatus,
        DerivedEvaluationStage progressStage,
        ScoringAlgorithm algorithm,
        BigDecimal technicalWeight,
        BigDecimal financialWeight,
        BigDecimal minimumTechnicalScore,
        int activeBidCount,
        int evaluatedBidCount,
        int qualifiedBidCount,
        Long recommendedBidId,
        List<RankedBidView> rankings
    ) {}
}
