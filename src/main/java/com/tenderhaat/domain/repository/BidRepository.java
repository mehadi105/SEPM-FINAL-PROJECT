package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.TenderStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Bid repository enforcing sealed-bid confidentiality: queries returning bid amounts or proposals
 * must scope either by supplierOrgId (own bid) or by post-closing tender status (CLOSED/AWARDED).
 */
public interface BidRepository extends JpaRepository<Bid, Long> {
    Optional<Bid> findByTenderIdAndSupplierOrgId(Long tenderId, Long supplierOrgId);

    List<Bid> findBySupplierOrgIdOrderBySubmittedAtDesc(Long supplierOrgId);

    @Query("""
        SELECT b FROM Bid b
        JOIN FETCH b.tender t
        JOIN FETCH t.buyerOrg
        JOIN FETCH b.supplierOrg
        JOIN FETCH b.submittedBy
        WHERE b.id = :id
        """)
    Optional<Bid> findWithDetailsById(@Param("id") Long id);

    @Query("""
        SELECT b FROM Bid b
        WHERE b.tender.id = :tenderId
          AND b.tender.status IN :allowedStatuses
        ORDER BY b.submittedAt ASC
        """)
    List<Bid> findByTenderIdAndTenderStatusIn(
        @Param("tenderId") Long tenderId,
        @Param("allowedStatuses") Collection<TenderStatus> allowedStatuses
    );

    @Query("""
        SELECT b FROM Bid b
        JOIN FETCH b.supplierOrg
        JOIN FETCH b.submittedBy
        WHERE b.tender.id = :tenderId
          AND b.tender.status IN (
              com.tenderhaat.domain.model.TenderStatus.CLOSED,
              com.tenderhaat.domain.model.TenderStatus.AWARDED
          )
        ORDER BY b.submittedAt ASC
        """)
    List<Bid> findOpenedBidsByTenderId(@Param("tenderId") Long tenderId);

    boolean existsByTenderIdAndSupplierOrgId(Long tenderId, Long supplierOrgId);
}
