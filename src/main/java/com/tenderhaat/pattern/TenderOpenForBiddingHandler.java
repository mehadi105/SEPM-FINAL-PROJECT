package com.tenderhaat.pattern;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;

public class TenderOpenForBiddingHandler extends AbstractBidValidationHandler {

    @Override
    protected void doValidate(BidValidationContext context) {
        Tender tender = context.tender();
        if (tender == null || tender.getStatus() != TenderStatus.PUBLISHED) {
            String current = tender != null && tender.getStatus() != null ? tender.getStatus().name() : "UNKNOWN";
            throw ApiException.conflict("Bids can only be submitted, updated, or withdrawn while tender is PUBLISHED (current: " + current + ")");
        }
    }
}
