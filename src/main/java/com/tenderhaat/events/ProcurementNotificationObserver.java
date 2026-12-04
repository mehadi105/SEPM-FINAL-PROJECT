package com.tenderhaat.events;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/**
 * Observer listening to committed procurement domain events and dispatching notifications
 * only after database transactions succeed.
 */
@Component
public class ProcurementNotificationObserver {

    private final List<NotificationChannel> channels;

    public ProcurementNotificationObserver(List<NotificationChannel> channels) {
        this.channels = channels == null ? List.of() : List.copyOf(channels);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRecommendationSubmitted(RecommendationSubmittedEvent event) {
        dispatch(new NotificationMessage(
            "RECOMMENDATION_SUBMITTED",
            event.buyerOrgId(),
            event.tenderId(),
            "Award recommendation ready for tender " + event.tenderCode(),
            "Committee recommended " + event.supplierOrgName()
                + " (bid #" + event.recommendedBidId() + ", score " + event.compositeScore() + ").",
            event.occurredAt()
        ));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTenderDecisionRecorded(TenderDecisionRecordedEvent event) {
        dispatch(new NotificationMessage(
            "DECISION_" + event.decision().name(),
            event.buyerOrgId(),
            event.tenderId(),
            "Tender " + event.tenderCode() + " recommendation " + event.decision().name(),
            event.comments(),
            event.occurredAt()
        ));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContractAwarded(ContractAwardedEvent event) {
        dispatch(new NotificationMessage(
            "CONTRACT_AWARDED",
            event.winningSupplierOrgId(),
            event.tenderId(),
            "Contract awarded for tender " + event.tenderCode(),
            "Winning supplier " + event.winningSupplierName() + " awarded amount " + event.awardAmount() + ".",
            event.occurredAt()
        ));
        dispatch(new NotificationMessage(
            "BUYER_AWARD_CONFIRMED",
            event.buyerOrgId(),
            event.tenderId(),
            "Contract award finalized for tender " + event.tenderCode(),
            "Award #" + event.awardId() + " issued to " + event.winningSupplierName() + ".",
            event.occurredAt()
        ));
    }

    private void dispatch(NotificationMessage message) {
        for (NotificationChannel channel : channels) {
            channel.send(message);
        }
    }
}
