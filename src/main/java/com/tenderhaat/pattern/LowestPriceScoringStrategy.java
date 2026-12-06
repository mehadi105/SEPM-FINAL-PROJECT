package com.tenderhaat.pattern;

import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Lowest-price compliant bidder strategy: normalizes price relative to the lowest eligible bid
 * while enforcing the minimum technical qualification threshold and budget cap.
 */
@Component
public class LowestPriceScoringStrategy implements ScoringStrategy {

    private static final BigDecimal HUNDRED = new BigDecimal("100.00");

    @Override
    public ScoringAlgorithm algorithm() {
        return ScoringAlgorithm.LOWEST_PRICE;
    }

    @Override
    public boolean isEligible(BidScoreInput target, ScoringCriteria criteria) {
        if (target == null || !target.qualified() || target.bid() == null) {
            return false;
        }
        Bid bid = target.bid();
        if (bid.getStatus() == BidStatus.WITHDRAWN || bid.getStatus() == BidStatus.DISQUALIFIED) {
            return false;
        }
        if (bid.getAmount() == null || bid.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        if (bid.getTender() != null && bid.getTender().getEstimatedBudget() != null
            && bid.getAmount().compareTo(bid.getTender().getEstimatedBudget()) > 0) {
            return false;
        }
        return target.technicalScore() != null
            && target.technicalScore().compareTo(criteria.minimumTechnicalScore()) >= 0;
    }

    @Override
    public BigDecimal computeScore(BidScoreInput target, List<BidScoreInput> compliantPool, ScoringCriteria criteria) {
        if (target.bid() == null || target.bid().getAmount() == null
            || target.bid().getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (!isEligible(target, criteria) || compliantPool == null || compliantPool.isEmpty()) {
            return target.financialScore() == null
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : target.financialScore().setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal lowestAmount = compliantPool.stream()
            .filter(input -> isEligible(input, criteria))
            .map(input -> input.bid().getAmount())
            .filter(Objects::nonNull)
            .min(BigDecimal::compareTo)
            .orElse(target.bid().getAmount());

        return lowestAmount
            .multiply(HUNDRED)
            .divide(target.bid().getAmount(), 2, RoundingMode.HALF_UP);
    }
}
