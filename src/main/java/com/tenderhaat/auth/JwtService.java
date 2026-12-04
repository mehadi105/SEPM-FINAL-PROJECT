package com.tenderhaat.auth;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.tenderhaat.common.ApiException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

@Service
public class JwtService {
    public static final String ISSUER = "tenderhaat";
    public static final String CLAIM_ROLE = "role";
    public static final String CLAIM_USER_ID = "uid";
    private static final int MIN_SECRET_LENGTH = 32;

    private final Algorithm algorithm;
    private final long expiryMinutes;
    private final Clock clock;
    private final RevokedTokenStore revokedTokenStore;
    private final JWTVerifier verifier;

    @Autowired
    public JwtService(
        @Value("${app.jwt.secret:${APP_JWT_SECRET:}}") String secret,
        @Value("${app.jwt.expiry-minutes:${APP_JWT_EXPIRY_MINUTES:120}}") long expiryMinutes,
        ObjectProvider<Clock> clockProvider,
        ObjectProvider<RevokedTokenStore> revokedTokenStoreProvider
    ) {
        this(
            secret,
            expiryMinutes,
            clockProvider.getIfAvailable(Clock::systemUTC),
            revokedTokenStoreProvider.getIfAvailable()
        );
    }

    public JwtService(String secret, long expiryMinutes, Clock clock, RevokedTokenStore revokedTokenStore) {
        if (secret == null || secret.isBlank() || secret.length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException("APP_JWT_SECRET must be configured with at least 32 characters");
        }
        if (expiryMinutes <= 0) {
            throw new IllegalStateException("JWT expiry-minutes must be positive");
        }
        this.algorithm = Algorithm.HMAC256(secret);
        this.expiryMinutes = expiryMinutes;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.revokedTokenStore = revokedTokenStore;
        this.verifier = ((JWTVerifier.BaseVerification) JWT.require(this.algorithm)
            .withIssuer(ISSUER))
            .build(this.clock);
    }

    public String issue(String email, String role) {
        return issue(email, role, null);
    }

    public String issue(String email, String role, Long userId) {
        if (email == null || email.isBlank()) {
            throw ApiException.badRequest("Subject email is required for JWT issuance");
        }
        String normalizedRole = SecurityRoles.normalizeAndValidate(role);
        Instant now = clock.instant();
        var builder = JWT.create()
            .withIssuer(ISSUER)
            .withSubject(email.trim().toLowerCase(Locale.ROOT))
            .withClaim(CLAIM_ROLE, normalizedRole)
            .withJWTId(UUID.randomUUID().toString())
            .withIssuedAt(Date.from(now))
            .withExpiresAt(Date.from(now.plus(expiryMinutes, ChronoUnit.MINUTES)));
        if (userId != null) {
            builder.withClaim(CLAIM_USER_ID, userId);
        }
        return builder.sign(algorithm);
    }

    public DecodedJWT verify(String token) {
        if (token == null || token.isBlank()) {
            throw new JWTVerificationException("Bearer token is empty");
        }
        DecodedJWT jwt = verifier.verify(token);
        String role = jwt.getClaim(CLAIM_ROLE).asString();
        if (role == null || !SecurityRoles.ALL_ROLES.contains(role)) {
            throw new JWTVerificationException("Token missing valid role claim");
        }
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            throw new JWTVerificationException("Token missing subject");
        }
        if (revokedTokenStore != null && jwt.getId() != null && revokedTokenStore.isRevoked(jwt.getId())) {
            throw new JWTVerificationException("Token revoked");
        }
        return jwt;
    }

    public String extractEmail(DecodedJWT jwt) {
        return jwt.getSubject();
    }

    public String extractRole(DecodedJWT jwt) {
        return jwt.getClaim(CLAIM_ROLE).asString();
    }

    public void revoke(String token) {
        DecodedJWT jwt = verify(token);
        if (revokedTokenStore == null) {
            throw ApiException.serviceUnavailable("Token revocation persistence is blocked pending database implementation");
        }
        if (jwt.getId() == null || jwt.getExpiresAt() == null) {
            throw new JWTVerificationException("Token cannot be revoked without jti and exp claims");
        }
        Long userId = jwt.getClaim(CLAIM_USER_ID).asLong();
        if (userId != null) {
            revokedTokenStore.revoke(jwt.getId(), jwt.getExpiresAt().toInstant(), userId);
        } else {
            revokedTokenStore.revoke(jwt.getId(), jwt.getExpiresAt().toInstant());
        }
    }

    public long getExpiryMinutes() {
        return expiryMinutes;
    }
}
