package com.tenderhaat.unit;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.tenderhaat.auth.JwtService;
import com.tenderhaat.auth.RevokedTokenStore;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtServiceTest {

    private static final String TEST_SECRET = "test-only-hmac-secret-minimum-32-characters-2026";
    private static final String OTHER_SECRET = "another-hmac-secret-with-at-least-32-characters";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-03T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Mock
    private RevokedTokenStore revokedTokenStore;

    @Test
    void rejectsMissingOrShortJwtSecret() {
        assertThrows(IllegalStateException.class, () -> new JwtService(null, 60, FIXED_CLOCK, null));
        assertThrows(IllegalStateException.class, () -> new JwtService("   ", 60, FIXED_CLOCK, null));
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short-secret", 60, FIXED_CLOCK, null));
        assertThrows(IllegalStateException.class, () -> new JwtService(TEST_SECRET, 0, FIXED_CLOCK, null));
    }

    @Test
    void issuesAndVerifiesTokenWithNormalizedSubjectRoleAndJti() {
        JwtService jwtService = new JwtService(TEST_SECRET, 60, FIXED_CLOCK, null);

        String token = jwtService.issue("  Buyer@Example.Test ", SecurityRoles.BUYER, 42L);
        DecodedJWT decoded = jwtService.verify(token);

        assertEquals(JwtService.ISSUER, decoded.getIssuer());
        assertEquals("buyer@example.test", jwtService.extractEmail(decoded));
        assertEquals(SecurityRoles.BUYER, jwtService.extractRole(decoded));
        assertEquals(42L, decoded.getClaim(JwtService.CLAIM_USER_ID).asLong());
        assertNotNull(decoded.getId());
        assertEquals(FIXED_NOW.plusSeconds(3600), decoded.getExpiresAtAsInstant());
    }

    @Test
    void rejectsTamperedWrongSecretAndMalformedTokens() {
        JwtService jwtService = new JwtService(TEST_SECRET, 60, FIXED_CLOCK, null);
        JwtService otherService = new JwtService(OTHER_SECRET, 60, FIXED_CLOCK, null);

        String token = jwtService.issue("seller@example.test", SecurityRoles.SELLER);
        String[] parts = token.split("\\.");
        String tampered = parts[0] + "." + parts[1] + ".invalidsignature";

        assertThrows(JWTVerificationException.class, () -> jwtService.verify(tampered));
        assertThrows(JWTVerificationException.class, () -> otherService.verify(token));
        assertThrows(JWTVerificationException.class, () -> jwtService.verify("not-a-jwt"));
        assertThrows(JWTVerificationException.class, () -> jwtService.verify(" "));
    }

    @Test
    void rejectsExpiredTokenUsingClock() {
        JwtService issuer = new JwtService(TEST_SECRET, 30, FIXED_CLOCK, null);
        String token = issuer.issue("admin@example.test", SecurityRoles.ADMIN);

        Clock expiredClock = Clock.fixed(FIXED_NOW.plusSeconds(31 * 60L), ZoneOffset.UTC);
        JwtService verifier = new JwtService(TEST_SECRET, 30, expiredClock, null);

        assertThrows(JWTVerificationException.class, () -> verifier.verify(token));
    }

    @Test
    void rejectsRevokedTokenAndDelegatesRevocationToStore() {
        JwtService jwtService = new JwtService(TEST_SECRET, 60, FIXED_CLOCK, revokedTokenStore);
        String token = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);
        DecodedJWT decoded = jwtService.verify(token);

        jwtService.revoke(token);
        verify(revokedTokenStore).revoke(eq(decoded.getId()), any(Instant.class));

        when(revokedTokenStore.isRevoked(decoded.getId())).thenReturn(true);
        assertThrows(JWTVerificationException.class, () -> jwtService.verify(token));
    }

    @Test
    void throwsServiceUnavailableOnRevokeWhenDatabaseStoreNotYetWired() {
        JwtService jwtService = new JwtService(TEST_SECRET, 60, FIXED_CLOCK, null);
        String token = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);

        ApiException ex = assertThrows(ApiException.class, () -> jwtService.revoke(token));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertNotEquals("", ex.getMessage());
    }
}
