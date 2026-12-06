package com.tenderhaat.dto;

import com.tenderhaat.domain.model.TenderStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

public final class TenderDtos {
    private TenderDtos() {}

    public record CreateTenderRequest(
        @Size(max = 64, message = "Tender code must not exceed 64 characters")
        String tenderCode,

        @NotBlank(message = "Title is required")
        @Size(min = 3, max = 255, message = "Title must be between 3 and 255 characters")
        String title,

        @NotBlank(message = "Description is required")
        @Size(min = 10, max = 10000, message = "Description must be between 10 and 10000 characters")
        String description,

        @NotNull(message = "Submission deadline is required")
        Instant submissionDeadline,

        @NotNull(message = "Estimated budget is required")
        @DecimalMin(value = "0.01", message = "Estimated budget must be greater than zero")
        BigDecimal estimatedBudget
    ) {}

    public record UpdateTenderRequest(
        @NotBlank(message = "Title is required")
        @Size(min = 3, max = 255, message = "Title must be between 3 and 255 characters")
        String title,

        @NotBlank(message = "Description is required")
        @Size(min = 10, max = 10000, message = "Description must be between 10 and 10000 characters")
        String description,

        @NotNull(message = "Submission deadline is required")
        Instant submissionDeadline,

        @NotNull(message = "Estimated budget is required")
        @DecimalMin(value = "0.01", message = "Estimated budget must be greater than zero")
        BigDecimal estimatedBudget
    ) {}

    public record CancelTenderRequest(
        @Size(max = 1000, message = "Cancellation reason must not exceed 1000 characters")
        String reason
    ) {}

    public record TenderSummaryResponse(
        Long id,
        String tenderCode,
        String title,
        String description,
        Long buyerOrgId,
        String buyerOrgName,
        TenderStatus status,
        Instant submissionDeadline,
        BigDecimal estimatedBudget,
        Instant createdAt,
        boolean biddingOpen
    ) {}

    public record TenderDetailResponse(
        Long id,
        String tenderCode,
        String title,
        String description,
        Long buyerOrgId,
        String buyerOrgName,
        Long createdById,
        String createdByName,
        TenderStatus status,
        Instant submissionDeadline,
        BigDecimal estimatedBudget,
        Instant createdAt,
        boolean biddingOpen
    ) {}
}
