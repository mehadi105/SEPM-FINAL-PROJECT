package com.tenderhaat.auth;

import java.time.Instant;

/**
 * Persistence boundary for revoked JWT IDs (jti).
 * To be implemented by the database layer once RevokedToken and RevokedTokenRepository are available.
 */
public interface RevokedTokenStore {
    boolean isRevoked(String tokenId);

    void revoke(String tokenId, Instant expiresAt);
}
