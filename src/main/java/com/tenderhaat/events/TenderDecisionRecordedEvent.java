package com.tenderhaat.events;

import com.tenderhaat.domain.model.DecisionType;

import java.time.Instant;

public record TenderDecisionRecordedEvent(
    Long tenderId,
    String tenderCode,
    Long buyerOrgId,
    DecisionType decision,
    Long actorUserId,
    String comments,
    Instant occurredAt
) {}
