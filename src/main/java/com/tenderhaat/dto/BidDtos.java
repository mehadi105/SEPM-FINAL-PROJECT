package com.tenderhaat.dto;

import com.tenderhaat.domain.model.BidStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

public final class BidDtos {
    private BidDtos() {}

    public record SubmitBidRequest(
        @NotNull(message = "Tender ID is required")
        Long tenderId,

        @NotNull(message = "Bid amount is required")
        @DecimalMin(value = "0.01", message = "Bid amount must be greater than zero")
        BigDecimal amount,

        @NotBlank(message = "Technical proposal is required")
        @Size(min = 10, max = 20000, message = "Technical proposal must be between 10 and 20000 characters")
        String technicalProposal
    ) {}

    public record UpdateBidRequest(
        @NotNull(message = "Bid amount is required")
        @DecimalMin(value = "0.01", message = "Bid amount must be greater than zero")
        BigDecimal amount,

        @NotBlank(message = "Technical proposal is required")
        @Size(min = 10, max = 20000, message = "Technical proposal must be between 10 and 20000 characters")
        String technicalProposal
    ) {}

    public record BidResponse(
        Long id,
        Long tenderId,
        String tenderCode,
        String tenderTitle,
        Long supplierOrgId,
        String supplierOrgName,
        Long submittedById,
        String submittedByName,
        BigDecimal amount,
        String technicalProposal,
        BidStatus status,
        Instant submittedAt
    ) {}
}
