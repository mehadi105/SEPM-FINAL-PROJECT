package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.ContractAward;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ContractAwardRepository extends JpaRepository<ContractAward, Long> {
    Optional<ContractAward> findByTenderId(Long tenderId);

    Optional<ContractAward> findByWinningBidId(Long winningBidId);

    boolean existsByTenderId(Long tenderId);

    @Query("""
        SELECT a FROM ContractAward a
        JOIN FETCH a.tender t
        JOIN FETCH t.buyerOrg
        JOIN FETCH a.winningBid b
        JOIN FETCH b.supplierOrg
        JOIN FETCH a.awardedBy
        WHERE t.id = :tenderId
        """)
    Optional<ContractAward> findWithDetailsByTenderId(@Param("tenderId") Long tenderId);

    @Query("""
        SELECT a FROM ContractAward a
        JOIN FETCH a.tender t
        JOIN FETCH t.buyerOrg
        JOIN FETCH a.winningBid b
        JOIN FETCH b.supplierOrg
        JOIN FETCH a.awardedBy
        WHERE t.buyerOrg.id = :orgId OR b.supplierOrg.id = :orgId
        ORDER BY a.awardedAt DESC, a.id DESC
        """)
    List<ContractAward> findAllByOrganizationId(@Param("orgId") Long orgId);
}
