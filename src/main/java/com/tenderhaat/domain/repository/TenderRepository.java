package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TenderRepository extends JpaRepository<Tender, Long>, JpaSpecificationExecutor<Tender> {
    Optional<Tender> findByTenderCode(String tenderCode);

    boolean existsByTenderCodeIgnoreCase(String tenderCode);

    @EntityGraph(attributePaths = {"buyerOrg", "createdBy"})
    Optional<Tender> findWithDetailsById(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Tender t JOIN FETCH t.buyerOrg JOIN FETCH t.createdBy WHERE t.id = :id")
    Optional<Tender> findLockedById(@Param("id") Long id);

    List<Tender> findByBuyerOrgIdOrderByCreatedAtDesc(Long buyerOrgId);

    List<Tender> findByStatusOrderBySubmissionDeadlineAsc(TenderStatus status);
}
