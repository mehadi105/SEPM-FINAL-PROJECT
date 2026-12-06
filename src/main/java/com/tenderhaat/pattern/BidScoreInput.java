package com.tenderhaat.pattern;

import com.tenderhaat.domain.model.Bid;

import java.math.BigDecimal;

/**
 * Aggregated bid and evaluation metrics evaluated by a {@link ScoringStrategy}.
 */
public record BidScoreInput(
    Bid bid,
    BigDecimal technicalScore,
    BigDecimal financialScore,
    boolean qualified
) {}
