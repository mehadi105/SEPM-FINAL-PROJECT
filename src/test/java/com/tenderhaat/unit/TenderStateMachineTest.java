package com.tenderhaat.unit;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.pattern.TenderStateMachine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenderStateMachineTest {

    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private TenderStateMachine stateMachine;
    private Organization buyerOrg;
    private User buyer;

    @BeforeEach
    void setUp() {
        stateMachine = new TenderStateMachine(FIXED_CLOCK);
        buyerOrg = new Organization("KUET Procurement", "REG-01", OrgType.BUYER);
        buyer = new User("buyer@kuet.test", "hash", "Buyer User", buyerOrg, true);
    }

    @Test
    void draftPublishesWhenInputsAndFutureDeadlineAreValid() {
        Tender draft = tenderWith(TenderStatus.DRAFT, NOW.plusSeconds(3600), new BigDecimal("50000.00"));

        TenderStatus next = stateMachine.publish(draft);

        assertEquals(TenderStatus.PUBLISHED, next);
        assertEquals(TenderStatus.PUBLISHED, draft.getStatus());
    }

    @Test
    void publishRejectsPastOrCurrentDeadlineAndInvalidBudget() {
        Tender equalDeadline = tenderWith(TenderStatus.DRAFT, NOW, new BigDecimal("1000.00"));
        ApiException deadlineEx = assertThrows(ApiException.class, () -> stateMachine.publish(equalDeadline));
        assertEquals(HttpStatus.BAD_REQUEST, deadlineEx.getStatus());

        Tender zeroBudget = tenderWith(TenderStatus.DRAFT, NOW.plusSeconds(600), BigDecimal.ZERO);
        ApiException budgetEx = assertThrows(ApiException.class, () -> stateMachine.publish(zeroBudget));
        assertEquals(HttpStatus.BAD_REQUEST, budgetEx.getStatus());
    }

    @Test
    void publishedClosesAtOrAfterDeadlineAndRejectsPrematureClose() {
        Tender active = tenderWith(TenderStatus.PUBLISHED, NOW.plusSeconds(60), new BigDecimal("15000.00"));
        ApiException early = assertThrows(ApiException.class, () -> stateMachine.close(active));
        assertEquals(HttpStatus.CONFLICT, early.getStatus());
        assertEquals(TenderStatus.PUBLISHED, active.getStatus());

        Tender atCutoff = tenderWith(TenderStatus.PUBLISHED, NOW, new BigDecimal("15000.00"));
        assertEquals(TenderStatus.CLOSED, stateMachine.close(atCutoff));
        assertEquals(TenderStatus.CLOSED, atCutoff.getStatus());
    }

    @Test
    void cancelsPreAwardStatesAndRejectsTerminalStates() {
        Tender draft = tenderWith(TenderStatus.DRAFT, NOW.plusSeconds(3600), new BigDecimal("1000.00"));
        assertEquals(TenderStatus.CANCELLED, stateMachine.cancel(draft));

        Tender published = tenderWith(TenderStatus.PUBLISHED, NOW.plusSeconds(3600), new BigDecimal("1000.00"));
        assertEquals(TenderStatus.CANCELLED, stateMachine.cancel(published));

        Tender closed = tenderWith(TenderStatus.CLOSED, NOW.minusSeconds(60), new BigDecimal("1000.00"));
        assertEquals(TenderStatus.CANCELLED, stateMachine.cancel(closed));

        Tender awarded = tenderWith(TenderStatus.AWARDED, NOW.minusSeconds(60), new BigDecimal("1000.00"));
        ApiException awardedEx = assertThrows(ApiException.class, () -> stateMachine.cancel(awarded));
        assertEquals(HttpStatus.CONFLICT, awardedEx.getStatus());

        Tender cancelled = tenderWith(TenderStatus.CANCELLED, NOW.plusSeconds(60), new BigDecimal("1000.00"));
        ApiException cancelledEx = assertThrows(ApiException.class, () -> stateMachine.cancel(cancelled));
        assertEquals(HttpStatus.CONFLICT, cancelledEx.getStatus());
    }

    @Test
    void onlyDraftIsEditableAndIllegalTransitionsAreBlocked() {
        Tender draft = tenderWith(TenderStatus.DRAFT, NOW.plusSeconds(3600), new BigDecimal("1000.00"));
        stateMachine.assertEditable(draft);
        assertTrue(stateMachine.isEditable(TenderStatus.DRAFT));
        assertFalse(stateMachine.isEditable(TenderStatus.PUBLISHED));

        for (TenderStatus nonDraft : Set.of(TenderStatus.PUBLISHED, TenderStatus.CLOSED, TenderStatus.AWARDED, TenderStatus.CANCELLED)) {
            Tender tender = tenderWith(nonDraft, NOW.plusSeconds(3600), new BigDecimal("1000.00"));
            ApiException ex = assertThrows(ApiException.class, () -> stateMachine.assertEditable(tender));
            assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        }

        Tender draftTender = tenderWith(TenderStatus.DRAFT, NOW.minusSeconds(60), new BigDecimal("1000.00"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> stateMachine.close(draftTender)).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> stateMachine.award(draftTender)).getStatus());

        Tender closedTender = tenderWith(TenderStatus.CLOSED, NOW.minusSeconds(60), new BigDecimal("1000.00"));
        assertEquals(TenderStatus.AWARDED, stateMachine.award(closedTender));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> stateMachine.publish(closedTender)).getStatus());
    }

    @Test
    void exposesAccurateTransitionMatrix() {
        assertTrue(stateMachine.canTransition(TenderStatus.DRAFT, TenderStatus.PUBLISHED));
        assertTrue(stateMachine.canTransition(TenderStatus.DRAFT, TenderStatus.CANCELLED));
        assertFalse(stateMachine.canTransition(TenderStatus.DRAFT, TenderStatus.CLOSED));
        assertFalse(stateMachine.canTransition(TenderStatus.PUBLISHED, TenderStatus.AWARDED));
        assertTrue(stateMachine.canTransition(TenderStatus.PUBLISHED, TenderStatus.CLOSED));
        assertTrue(stateMachine.canTransition(TenderStatus.CLOSED, TenderStatus.AWARDED));
        assertTrue(stateMachine.allowedTargets(TenderStatus.AWARDED).isEmpty());
        assertTrue(stateMachine.allowedTargets(TenderStatus.CANCELLED).isEmpty());
    }

    private Tender tenderWith(TenderStatus status, Instant deadline, BigDecimal budget) {
        return new Tender(
            "TH-2026-001",
            "Lab Server Supply",
            "Supply and install rack servers with warranty",
            buyerOrg,
            buyer,
            status,
            deadline,
            budget
        );
    }
}
