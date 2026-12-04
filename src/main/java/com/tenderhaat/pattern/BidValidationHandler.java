package com.tenderhaat.pattern;

public interface BidValidationHandler {
    BidValidationHandler setNext(BidValidationHandler next);

    void validate(BidValidationContext context);
}
