package com.tenderhaat.pattern;

import com.tenderhaat.common.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Factory / strategy resolver selecting the concrete {@link ScoringStrategy} for an evaluation algorithm.
 */
@Component
public class ScoringStrategyFactory {

    private final Map<ScoringAlgorithm, ScoringStrategy> strategies = new EnumMap<>(ScoringAlgorithm.class);

    public ScoringStrategyFactory() {
        this(List.of(
            new WeightedScoringStrategy(),
            new LowestPriceScoringStrategy(),
            new QualityCostScoringStrategy()
        ));
    }

    @Autowired
    public ScoringStrategyFactory(List<ScoringStrategy> registeredStrategies) {
        if (registeredStrategies == null || registeredStrategies.isEmpty()) {
            throw new IllegalStateException("At least one ScoringStrategy bean must be registered");
        }
        for (ScoringStrategy strategy : registeredStrategies) {
            strategies.put(strategy.algorithm(), strategy);
        }
    }

    public ScoringStrategy resolve(ScoringAlgorithm algorithm) {
        ScoringAlgorithm key = algorithm == null ? ScoringAlgorithm.WEIGHTED_SCORE : algorithm;
        ScoringStrategy strategy = strategies.get(key);
        if (strategy == null) {
            throw ApiException.badRequest("Unsupported scoring algorithm: " + key);
        }
        return strategy;
    }
}
