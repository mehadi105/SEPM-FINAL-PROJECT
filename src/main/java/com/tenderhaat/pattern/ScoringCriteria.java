package com.tenderhaat.pattern;

import com.tenderhaat.common.ApiException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Validated scoring configuration passed to a {@link ScoringStrategy}.
 */
public record ScoringCriteria(
    ScoringAlgorithm algorithm,
    BigDecimal technicalWeight,
    BigDecimal financialWeight,
    BigDecimal minimumTechnicalScore
) {
    private static final BigDecimal HUNDRED = new BigDecimal("100.00");

    public static ScoringCriteria defaultsFor(ScoringAlgorithm algorithm) {
        ScoringAlgorithm resolved = algorithm == null ? ScoringAlgorithm.WEIGHTED_SCORE : algorithm;
        return switch (resolved) {
            case WEIGHTED_SCORE -> new ScoringCriteria(
                ScoringAlgorithm.WEIGHTED_SCORE,
                new BigDecimal("0.60"),
                new BigDecimal("0.40"),
                new BigDecimal("50.00")
            );
            case QCBS -> new ScoringCriteria(
                ScoringAlgorithm.QCBS,
                new BigDecimal("0.70"),
                new BigDecimal("0.30"),
                new BigDecimal("70.00")
            );
            case LOWEST_PRICE -> new ScoringCriteria(
                ScoringAlgorithm.LOWEST_PRICE,
                BigDecimal.ZERO,
                BigDecimal.ONE,
                new BigDecimal("60.00")
            );
        };
    }

    public static ScoringCriteria resolve(
        ScoringAlgorithm algorithm,
        BigDecimal technicalWeight,
        BigDecimal financialWeight,
        BigDecimal minimumTechnicalScore
    ) {
        ScoringCriteria defaults = defaultsFor(algorithm);
        BigDecimal techW = technicalWeight != null ? technicalWeight : defaults.technicalWeight();
        BigDecimal finW = financialWeight != null ? financialWeight : defaults.financialWeight();
        BigDecimal minTech = minimumTechnicalScore != null ? minimumTechnicalScore : defaults.minimumTechnicalScore();

        if (minTech.compareTo(BigDecimal.ZERO) < 0 || minTech.compareTo(HUNDRED) > 0) {
            throw ApiException.badRequest("Minimum technical score must be between 0 and 100");
        }
        if (defaults.algorithm() != ScoringAlgorithm.LOWEST_PRICE) {
            if (techW.compareTo(BigDecimal.ZERO) < 0 || finW.compareTo(BigDecimal.ZERO) < 0) {
                throw ApiException.badRequest("Scoring weights must not be negative");
            }
            BigDecimal sum = techW.add(finW).setScale(2, RoundingMode.HALF_UP);
            if (sum.compareTo(BigDecimal.ONE.setScale(2, RoundingMode.HALF_UP)) != 0
                && sum.compareTo(HUNDRED) != 0) {
                throw ApiException.badRequest("Technical and financial weights must sum to 1.00 or 100.00");
            }
            if (sum.compareTo(HUNDRED) == 0) {
                techW = techW.divide(HUNDRED, 4, RoundingMode.HALF_UP);
                finW = finW.divide(HUNDRED, 4, RoundingMode.HALF_UP);
            }
        }
        return new ScoringCriteria(defaults.algorithm(), techW, finW, minTech.setScale(2, RoundingMode.HALF_UP));
    }
}
