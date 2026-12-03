package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.BidEvaluation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BidEvaluationRepository extends JpaRepository<BidEvaluation, Long> {
    List<BidEvaluation> findByBidId(Long bidId);

    boolean existsByBidIdAndEvaluatorId(Long bidId, Long evaluatorId);
}
