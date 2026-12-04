package com.tenderhaat.pattern;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.pattern.BidValidationContext.BidValidationOperation;

import java.math.BigDecimal;

public class BidAmountAndProposalHandler extends AbstractBidValidationHandler {

    @Override
    protected void doValidate(BidValidationContext context) {
        if (context.operation() == BidValidationOperation.WITHDRAW) {
            return;
        }

        BigDecimal amount = context.amount();
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw ApiException.badRequest("Bid amount must be greater than zero");
        }

        Tender tender = context.tender();
        if (tender != null && tender.getEstimatedBudget() != null
            && amount.compareTo(tender.getEstimatedBudget()) > 0) {
            throw ApiException.badRequest("Bid amount must not exceed tender estimated budget");
        }

        String proposal = context.technicalProposal();
        if (proposal == null || proposal.isBlank()) {
            throw ApiException.badRequest("Technical proposal is required");
        }
    }
}
