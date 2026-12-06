package com.tenderhaat.pattern;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Tender;

import java.time.Instant;

public class BidDeadlineHandler extends AbstractBidValidationHandler {

    @Override
    protected void doValidate(BidValidationContext context) {
        Tender tender = context.tender();
        Instant now = context.now();
        if (tender == null || tender.getSubmissionDeadline() == null || now == null) {
            throw ApiException.badRequest("Tender submission deadline and current timestamp are required");
        }
        if (!now.isBefore(tender.getSubmissionDeadline())) {
            throw ApiException.conflict("Bidding window has closed for this tender");
        }
    }
}
