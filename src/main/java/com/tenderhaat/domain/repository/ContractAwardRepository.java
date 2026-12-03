package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.ContractAward;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ContractAwardRepository extends JpaRepository<ContractAward, Long> {
    Optional<ContractAward> findByTenderId(Long tenderId);

    Optional<ContractAward> findByWinningBidId(Long winningBidId);
}
