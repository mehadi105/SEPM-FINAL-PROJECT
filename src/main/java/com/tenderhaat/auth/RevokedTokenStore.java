package com.tenderhaat.auth;

import java.time.Instant;

/**
 * Persistence boundary for revoked JWT IDs (jti).
 */
public interface RevokedTokenStore {
    boolean isRevoked(String tokenId);

    void revoke(String tokenId, Instant expiresAt);

    default void revoke(String tokenId, Instant expiresAt, Long userId) {
        revoke(tokenId, expiresAt);
    }
}
