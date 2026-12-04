package com.tenderhaat.events;

import com.tenderhaat.pattern.ScoringAlgorithm;

import java.math.BigDecimal;
import java.time.Instant;

public record RecommendationSubmittedEvent(
    Long tenderId,
    String tenderCode,
    Long recommendedBidId,
    Long buyerOrgId,
    String supplierOrgName,
    BigDecimal bidAmount,
    ScoringAlgorithm algorithm,
    BigDecimal compositeScore,
    String comments,
    Instant occurredAt
) {}
