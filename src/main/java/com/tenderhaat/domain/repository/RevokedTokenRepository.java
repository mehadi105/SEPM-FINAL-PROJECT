package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.RevokedToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

public interface RevokedTokenRepository extends JpaRepository<RevokedToken, Long> {
    boolean existsByTokenJti(String tokenJti);

    Optional<RevokedToken> findByTokenJti(String tokenJti);

    long deleteByExpiresAtBefore(Instant cutoff);
}
