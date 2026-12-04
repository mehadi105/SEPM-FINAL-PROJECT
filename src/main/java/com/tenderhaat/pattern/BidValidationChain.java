package com.tenderhaat.pattern;

import org.springframework.stereotype.Component;

/**
 * Assembles the Chain of Responsibility pipeline for sealed-bid validation.
 */
@Component
public class BidValidationChain {

    private final BidValidationHandler head;

    public BidValidationChain() {
        BidValidationHandler eligibility = new SupplierEligibilityHandler();
        BidValidationHandler tenderOpen = new TenderOpenForBiddingHandler();
        BidValidationHandler deadline = new BidDeadlineHandler();
        BidValidationHandler duplicateOrState = new DuplicateAndWithdrawStateHandler();
        BidValidationHandler amountAndProposal = new BidAmountAndProposalHandler();

        eligibility
            .setNext(tenderOpen)
            .setNext(deadline)
            .setNext(duplicateOrState)
            .setNext(amountAndProposal);

        this.head = eligibility;
    }

    public void validate(BidValidationContext context) {
        head.validate(context);
    }
}
