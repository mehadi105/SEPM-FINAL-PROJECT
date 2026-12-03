package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TenderRepository extends JpaRepository<Tender, Long> {
    Optional<Tender> findByTenderCode(String tenderCode);

    List<Tender> findByBuyerOrgIdOrderByCreatedAtDesc(Long buyerOrgId);

    List<Tender> findByStatusOrderBySubmissionDeadlineAsc(TenderStatus status);
}
