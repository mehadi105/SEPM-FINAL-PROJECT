package com.tenderhaat.pattern;

import com.tenderhaat.domain.model.BidStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Balanced weighted-average scoring strategy (default 60% technical, 40% financial).
 */
@Component
public class WeightedScoringStrategy implements ScoringStrategy {

    @Override
    public ScoringAlgorithm algorithm() {
        return ScoringAlgorithm.WEIGHTED_SCORE;
    }

    @Override
    public boolean isEligible(BidScoreInput target, ScoringCriteria criteria) {
        return target != null
            && target.qualified()
            && target.bid() != null
            && target.bid().getStatus() != BidStatus.WITHDRAWN
            && target.bid().getStatus() != BidStatus.DISQUALIFIED
            && target.technicalScore() != null
            && target.technicalScore().compareTo(criteria.minimumTechnicalScore()) >= 0;
    }

    @Override
    public BigDecimal computeScore(BidScoreInput target, List<BidScoreInput> compliantPool, ScoringCriteria criteria) {
        BigDecimal techWeighted = target.technicalScore().multiply(criteria.technicalWeight());
        BigDecimal finWeighted = target.financialScore().multiply(criteria.financialWeight());
        return techWeighted.add(finWeighted).setScale(2, RoundingMode.HALF_UP);
    }
}
