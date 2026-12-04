package com.tenderhaat.auth;

import com.tenderhaat.domain.model.RevokedToken;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.RevokedTokenRepository;
import com.tenderhaat.domain.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class JpaRevokedTokenStore implements RevokedTokenStore {

    private final RevokedTokenRepository revokedTokenRepository;
    private final UserRepository userRepository;

    public JpaRevokedTokenStore(RevokedTokenRepository revokedTokenRepository, UserRepository userRepository) {
        this.revokedTokenRepository = revokedTokenRepository;
        this.userRepository = userRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isRevoked(String tokenId) {
        if (tokenId == null || tokenId.isBlank()) {
            return false;
        }
        return revokedTokenRepository.existsByTokenJti(tokenId);
    }

    @Override
    @Transactional
    public void revoke(String tokenId, Instant expiresAt) {
        revoke(tokenId, expiresAt, null);
    }

    @Override
    @Transactional
    public void revoke(String tokenId, Instant expiresAt, Long userId) {
        if (revokedTokenRepository.existsByTokenJti(tokenId)) {
            return;
        }
        User user = userId == null ? null : userRepository.findById(userId).orElse(null);
        revokedTokenRepository.saveAndFlush(new RevokedToken(tokenId, user, expiresAt));
    }
}
