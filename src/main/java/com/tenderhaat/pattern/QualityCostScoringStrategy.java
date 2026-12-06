package com.tenderhaat.pattern;

import com.tenderhaat.domain.model.BidStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Quality-and-Cost-Based Selection (QCBS) favoring technical quality (default 70/30, min technical 70.00).
 */
@Component
public class QualityCostScoringStrategy implements ScoringStrategy {

    @Override
    public ScoringAlgorithm algorithm() {
        return ScoringAlgorithm.QCBS;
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
