package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.BidEvaluation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BidEvaluationRepository extends JpaRepository<BidEvaluation, Long> {
    List<BidEvaluation> findByBidId(Long bidId);

    boolean existsByBidIdAndEvaluatorId(Long bidId, Long evaluatorId);

    Optional<BidEvaluation> findByBidIdAndEvaluatorId(Long bidId, Long evaluatorId);

    @Query("""
        SELECT e FROM BidEvaluation e
        JOIN FETCH e.bid b
        JOIN FETCH b.tender t
        JOIN FETCH t.buyerOrg
        JOIN FETCH b.supplierOrg
        JOIN FETCH e.evaluator
        WHERE e.id = :id
        """)
    Optional<BidEvaluation> findWithDetailsById(@Param("id") Long id);

    @Query("""
        SELECT e FROM BidEvaluation e
        JOIN FETCH e.bid b
        JOIN FETCH b.supplierOrg
        JOIN FETCH e.evaluator
        WHERE b.tender.id = :tenderId
        ORDER BY e.evaluatedAt ASC, e.id ASC
        """)
    List<BidEvaluation> findByTenderIdWithDetails(@Param("tenderId") Long tenderId);

    long countByBidTenderId(Long tenderId);
}
