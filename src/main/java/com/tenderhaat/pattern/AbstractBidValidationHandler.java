package com.tenderhaat.pattern;

public abstract class AbstractBidValidationHandler implements BidValidationHandler {
    private BidValidationHandler next;

    @Override
    public BidValidationHandler setNext(BidValidationHandler next) {
        this.next = next;
        return next;
    }

    @Override
    public final void validate(BidValidationContext context) {
        doValidate(context);
        if (next != null) {
            next.validate(context);
        }
    }

    protected abstract void doValidate(BidValidationContext context);
}
