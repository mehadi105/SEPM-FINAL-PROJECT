package com.tenderhaat.pattern;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.pattern.BidValidationContext.BidValidationOperation;

public class DuplicateAndWithdrawStateHandler extends AbstractBidValidationHandler {

    @Override
    protected void doValidate(BidValidationContext context) {
        Bid existing = context.existingBid();
        BidValidationOperation op = context.operation();

        if (op == BidValidationOperation.SUBMIT) {
            if (existing != null && existing.getStatus() != BidStatus.WITHDRAWN) {
                throw ApiException.conflict("Supplier organization has already submitted an active bid for this tender");
            }
            return;
        }

        if (existing == null) {
            throw ApiException.notFound("Bid");
        }
        if (existing.getStatus() != BidStatus.SUBMITTED) {
            throw ApiException.conflict("Only SUBMITTED bids can be updated or withdrawn (current: " + existing.getStatus() + ")");
        }
    }
}
