package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.ApprovalDecision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ApprovalDecisionRepository extends JpaRepository<ApprovalDecision, Long> {
    List<ApprovalDecision> findByTenderIdOrderByDecidedAtDesc(Long tenderId);
}
