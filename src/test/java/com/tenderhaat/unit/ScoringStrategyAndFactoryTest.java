package com.tenderhaat.unit;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.pattern.BidScoreInput;
import com.tenderhaat.pattern.LowestPriceScoringStrategy;
import com.tenderhaat.pattern.QualityCostScoringStrategy;
import com.tenderhaat.pattern.ScoringAlgorithm;
import com.tenderhaat.pattern.ScoringCriteria;
import com.tenderhaat.pattern.ScoringStrategy;
import com.tenderhaat.pattern.ScoringStrategyFactory;
import com.tenderhaat.pattern.WeightedScoringStrategy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScoringStrategyAndFactoryTest {

    private final ScoringStrategyFactory factory = new ScoringStrategyFactory();

    @Test
    void factoryResolvesExpectedStrategyImplementationsAndDefaultsToWeighted() {
        assertInstanceOf(WeightedScoringStrategy.class, factory.resolve(null));
        assertInstanceOf(WeightedScoringStrategy.class, factory.resolve(ScoringAlgorithm.WEIGHTED_SCORE));
        assertInstanceOf(LowestPriceScoringStrategy.class, factory.resolve(ScoringAlgorithm.LOWEST_PRICE));
        assertInstanceOf(QualityCostScoringStrategy.class, factory.resolve(ScoringAlgorithm.QCBS));
    }

    @Test
    void criteriaValidatesWeightSumAndNormalizesPercentageWeights() {
        ScoringCriteria normalized = ScoringCriteria.resolve(
            ScoringAlgorithm.WEIGHTED_SCORE,
            new BigDecimal("65"),
            new BigDecimal("35"),
            new BigDecimal("55")
        );
        assertEquals(0, new BigDecimal("0.65").compareTo(normalized.technicalWeight()));
        assertEquals(0, new BigDecimal("0.35").compareTo(normalized.financialWeight()));

        assertThrows(
            ApiException.class,
            () -> ScoringCriteria.resolve(
                ScoringAlgorithm.WEIGHTED_SCORE,
                new BigDecimal("0.70"),
                new BigDecimal("0.40"),
                null
            )
        );
    }

    @Test
    void weightedAndQcbsStrategiesScoreAndCheckTechnicalThresholds() {
        Tender tender = sampleTender("100000.00");
        Bid bid = new Bid(tender, sampleOrg("Alpha"), null, new BigDecimal("90000.00"), "Proposal", BidStatus.QUALIFIED);
        BidScoreInput input = new BidScoreInput(bid, new BigDecimal("85.00"), new BigDecimal("70.00"), true);

        ScoringCriteria weightedCriteria = ScoringCriteria.defaultsFor(ScoringAlgorithm.WEIGHTED_SCORE);
        ScoringStrategy weighted = factory.resolve(ScoringAlgorithm.WEIGHTED_SCORE);
        assertTrue(weighted.isEligible(input, weightedCriteria));
        assertEquals(new BigDecimal("79.00"), weighted.computeScore(input, List.of(input), weightedCriteria));

        BidScoreInput lowTech = new BidScoreInput(bid, new BigDecimal("65.00"), new BigDecimal("95.00"), true);
        ScoringCriteria qcbsCriteria = ScoringCriteria.defaultsFor(ScoringAlgorithm.QCBS);
        ScoringStrategy qcbs = factory.resolve(ScoringAlgorithm.QCBS);
        assertFalse(qcbs.isEligible(lowTech, qcbsCriteria));
        assertTrue(qcbs.isEligible(input, qcbsCriteria));
        assertEquals(new BigDecimal("80.50"), qcbs.computeScore(input, List.of(input), qcbsCriteria));
    }

    @Test
    void lowestPriceStrategyScoresLowestCompliantPriceAtHundredAndExcludesNonCompliant() {
        Tender tender = sampleTender("100000.00");
        Bid lowNonCompliant = new Bid(tender, sampleOrg("Cheap Weak"), null, new BigDecimal("50000.00"), "P", BidStatus.QUALIFIED);
        Bid lowCompliant = new Bid(tender, sampleOrg("Best Value"), null, new BigDecimal("80000.00"), "P", BidStatus.QUALIFIED);
        Bid higherCompliant = new Bid(tender, sampleOrg("Higher Cost"), null, new BigDecimal("100000.00"), "P", BidStatus.QUALIFIED);

        BidScoreInput weakInput = new BidScoreInput(lowNonCompliant, new BigDecimal("40.00"), new BigDecimal("95.00"), true);
        BidScoreInput bestInput = new BidScoreInput(lowCompliant, new BigDecimal("75.00"), new BigDecimal("90.00"), true);
        BidScoreInput highInput = new BidScoreInput(higherCompliant, new BigDecimal("80.00"), new BigDecimal("70.00"), true);

        ScoringCriteria criteria = ScoringCriteria.defaultsFor(ScoringAlgorithm.LOWEST_PRICE);
        ScoringStrategy strategy = factory.resolve(ScoringAlgorithm.LOWEST_PRICE);

        assertFalse(strategy.isEligible(weakInput, criteria));
        List<BidScoreInput> pool = List.of(bestInput, highInput);
        assertEquals(new BigDecimal("100.00"), strategy.computeScore(bestInput, pool, criteria));
        assertEquals(new BigDecimal("80.00"), strategy.computeScore(highInput, pool, criteria));
    }

    private Tender sampleTender(String budget) {
        return new Tender(
            "TH-TEST-1",
            "Sample Tender",
            "Description",
            sampleOrg("Buyer Org"),
            null,
            TenderStatus.CLOSED,
            Instant.parse("2026-12-04T00:00:00Z"),
            new BigDecimal(budget)
        );
    }

    private Organization sampleOrg(String name) {
        return new Organization(name, null, com.tenderhaat.domain.model.OrgType.SUPPLIER);
    }
}
