package com.tenderhaat.pattern;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * State pattern implementation governing legal TenderStatus transitions and invariants
 * across the five persisted schema states (DRAFT, PUBLISHED, CLOSED, AWARDED, CANCELLED).
 */
@Component
public class TenderStateMachine {

    private final Clock clock;
    private final Map<TenderStatus, TenderState> states = new EnumMap<>(TenderStatus.class);

    public TenderStateMachine() {
        this(Clock.systemUTC());
    }

    @Autowired
    public TenderStateMachine(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
        states.put(TenderStatus.DRAFT, new DraftState());
        states.put(TenderStatus.PUBLISHED, new PublishedState());
        states.put(TenderStatus.CLOSED, new ClosedState());
        states.put(TenderStatus.AWARDED, new AwardedState());
        states.put(TenderStatus.CANCELLED, new CancelledState());
    }

    public void assertEditable(Tender tender) {
        stateOf(tender).assertEditable(tender);
    }

    public boolean isEditable(TenderStatus status) {
        return status == TenderStatus.DRAFT;
    }

    public TenderStatus publish(Tender tender) {
        return publish(tender, clock.instant());
    }

    public TenderStatus publish(Tender tender, Instant now) {
        Instant timestamp = Objects.requireNonNull(now, "Current timestamp is required");
        return stateOf(tender).publish(tender, timestamp);
    }

    public TenderStatus close(Tender tender) {
        return close(tender, clock.instant());
    }

    public TenderStatus close(Tender tender, Instant now) {
        Instant timestamp = Objects.requireNonNull(now, "Current timestamp is required");
        return stateOf(tender).close(tender, timestamp);
    }

    public TenderStatus cancel(Tender tender) {
        return stateOf(tender).cancel(tender);
    }

    public TenderStatus award(Tender tender) {
        return stateOf(tender).award(tender);
    }

    public boolean canTransition(TenderStatus from, TenderStatus to) {
        if (from == null || to == null) {
            return false;
        }
        return stateFor(from).allowedTargets().contains(to);
    }

    public Set<TenderStatus> allowedTargets(TenderStatus from) {
        if (from == null) {
            return Set.of();
        }
        return stateFor(from).allowedTargets();
    }

    private TenderState stateOf(Tender tender) {
        if (tender == null || tender.getStatus() == null) {
            throw ApiException.badRequest("Tender and status are required");
        }
        return stateFor(tender.getStatus());
    }

    private TenderState stateFor(TenderStatus status) {
        TenderState handler = states.get(status);
        if (handler == null) {
            throw ApiException.badRequest("Unsupported tender status: " + status);
        }
        return handler;
    }

    private interface TenderState {
        TenderStatus status();

        Set<TenderStatus> allowedTargets();

        default void assertEditable(Tender tender) {
            throw ApiException.conflict("Only DRAFT tenders can be modified or deleted (current: " + status() + ")");
        }

        default TenderStatus publish(Tender tender, Instant now) {
            throw ApiException.conflict("Cannot publish tender from state " + status());
        }

        default TenderStatus close(Tender tender, Instant now) {
            throw ApiException.conflict("Cannot close tender from state " + status());
        }

        default TenderStatus cancel(Tender tender) {
            throw ApiException.conflict("Cannot cancel tender from terminal state " + status());
        }

        default TenderStatus award(Tender tender) {
            throw ApiException.conflict("Cannot award tender from state " + status());
        }
    }

    private static final class DraftState implements TenderState {
        private static final Set<TenderStatus> TARGETS =
            Set.copyOf(EnumSet.of(TenderStatus.PUBLISHED, TenderStatus.CANCELLED));

        @Override
        public TenderStatus status() {
            return TenderStatus.DRAFT;
        }

        @Override
        public Set<TenderStatus> allowedTargets() {
            return TARGETS;
        }

        @Override
        public void assertEditable(Tender tender) {
            // Draft tenders are mutable by their owning buyer.
        }

        @Override
        public TenderStatus publish(Tender tender, Instant now) {
            if (tender.getTitle() == null || tender.getTitle().isBlank()
                || tender.getDescription() == null || tender.getDescription().isBlank()
                || tender.getTenderCode() == null || tender.getTenderCode().isBlank()) {
                throw ApiException.badRequest("Tender code, title, and description are required before publishing");
            }
            if (tender.getEstimatedBudget() == null
                || tender.getEstimatedBudget().compareTo(BigDecimal.ZERO) <= 0) {
                throw ApiException.badRequest("Estimated budget must be greater than zero before publishing");
            }
            Instant deadline = tender.getSubmissionDeadline();
            if (deadline == null || !deadline.isAfter(now)) {
                throw ApiException.badRequest("Submission deadline must be in the future to publish");
            }
            tender.setStatus(TenderStatus.PUBLISHED);
            return TenderStatus.PUBLISHED;
        }

        @Override
        public TenderStatus cancel(Tender tender) {
            tender.setStatus(TenderStatus.CANCELLED);
            return TenderStatus.CANCELLED;
        }
    }

    private static final class PublishedState implements TenderState {
        private static final Set<TenderStatus> TARGETS =
            Set.copyOf(EnumSet.of(TenderStatus.CLOSED, TenderStatus.CANCELLED));

        @Override
        public TenderStatus status() {
            return TenderStatus.PUBLISHED;
        }

        @Override
        public Set<TenderStatus> allowedTargets() {
            return TARGETS;
        }

        @Override
        public TenderStatus close(Tender tender, Instant now) {
            Instant deadline = tender.getSubmissionDeadline();
            if (deadline == null) {
                throw ApiException.badRequest("Submission deadline is missing on tender");
            }
            if (now.isBefore(deadline)) {
                throw ApiException.conflict("Tender cannot be closed before its submission deadline");
            }
            tender.setStatus(TenderStatus.CLOSED);
            return TenderStatus.CLOSED;
        }

        @Override
        public TenderStatus cancel(Tender tender) {
            tender.setStatus(TenderStatus.CANCELLED);
            return TenderStatus.CANCELLED;
        }
    }

    private static final class ClosedState implements TenderState {
        private static final Set<TenderStatus> TARGETS =
            Set.copyOf(EnumSet.of(TenderStatus.AWARDED, TenderStatus.CANCELLED));

        @Override
        public TenderStatus status() {
            return TenderStatus.CLOSED;
        }

        @Override
        public Set<TenderStatus> allowedTargets() {
            return TARGETS;
        }

        @Override
        public TenderStatus award(Tender tender) {
            tender.setStatus(TenderStatus.AWARDED);
            return TenderStatus.AWARDED;
        }

        @Override
        public TenderStatus cancel(Tender tender) {
            tender.setStatus(TenderStatus.CANCELLED);
            return TenderStatus.CANCELLED;
        }
    }

    private static final class AwardedState implements TenderState {
        @Override
        public TenderStatus status() {
            return TenderStatus.AWARDED;
        }

        @Override
        public Set<TenderStatus> allowedTargets() {
            return Set.of();
        }
    }

    private static final class CancelledState implements TenderState {
        @Override
        public TenderStatus status() {
            return TenderStatus.CANCELLED;
        }

        @Override
        public Set<TenderStatus> allowedTargets() {
            return Set.of();
        }
    }
}
