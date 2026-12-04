package com.tenderhaat.pattern;

import java.math.BigDecimal;
import java.util.List;

/**
 * Strategy abstraction for bid eligibility threshold checks and composite scoring.
 */
public interface ScoringStrategy {
    ScoringAlgorithm algorithm();

    boolean isEligible(BidScoreInput target, ScoringCriteria criteria);

    BigDecimal computeScore(BidScoreInput target, List<BidScoreInput> compliantPool, ScoringCriteria criteria);
}
