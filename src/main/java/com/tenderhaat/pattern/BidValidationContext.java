package com.tenderhaat.pattern;

import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.User;

import java.math.BigDecimal;
import java.time.Instant;

public record BidValidationContext(
    BidValidationOperation operation,
    Tender tender,
    Organization supplierOrg,
    User sellerUser,
    Bid existingBid,
    BigDecimal amount,
    String technicalProposal,
    Instant now
) {
    public enum BidValidationOperation {
        SUBMIT,
        UPDATE,
        WITHDRAW
    }
}
