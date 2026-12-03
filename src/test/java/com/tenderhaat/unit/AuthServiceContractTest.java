package com.tenderhaat.unit;

import com.tenderhaat.auth.AuthAccountGateway;
import com.tenderhaat.auth.AuthService;
import com.tenderhaat.auth.JwtService;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.config.SecurityConfig;
import com.tenderhaat.dto.AuthDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceContractTest {

    private static final String TEST_SECRET = "test-only-hmac-secret-minimum-32-characters-2026";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC);

    @Mock
    private ObjectProvider<AuthAccountGateway> gatewayProvider;

    @Mock
    private AuthAccountGateway gateway;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new SecurityConfig().passwordEncoder();
        jwtService = new JwtService(TEST_SECRET, 120, FIXED_CLOCK, null);
    }

    @Test
    void blocksPublicRegistrationAsAdmin() {
        AuthService service = new AuthService(passwordEncoder, jwtService, gatewayProvider);
        var adminRequest = new AuthDtos.RegisterRequest(
            "Attempted Admin",
            "admin@example.test",
            "StrongPassword#2026",
            SecurityRoles.ADMIN,
            null
        );

        ApiException ex = assertThrows(ApiException.class, () -> service.register(adminRequest));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        verifyNoInteractions(gateway);
    }

    @Test
    void requiresCompanyNameForBothBuyerAndSellerRegistration() {
        AuthService service = new AuthService(passwordEncoder, jwtService, gatewayProvider);
        var sellerRequest = new AuthDtos.RegisterRequest(
            "Supplier Rep",
            "seller@example.test",
            "StrongPassword#2026",
            SecurityRoles.SELLER,
            "   "
        );
        var buyerRequest = new AuthDtos.RegisterRequest(
            "Buyer Rep",
            "buyer@example.test",
            "StrongPassword#2026",
            SecurityRoles.BUYER,
            null
        );

        ApiException sellerEx = assertThrows(ApiException.class, () -> service.register(sellerRequest));
        assertEquals(HttpStatus.BAD_REQUEST, sellerEx.getStatus());

        ApiException buyerEx = assertThrows(ApiException.class, () -> service.register(buyerRequest));
        assertEquals(HttpStatus.BAD_REQUEST, buyerEx.getStatus());
    }

    @Test
    void rejectsUnsupportedRole() {
        AuthService service = new AuthService(passwordEncoder, jwtService, gatewayProvider);
        var invalidRole = new AuthDtos.RegisterRequest(
            "Unknown Role",
            "user@example.test",
            "StrongPassword#2026",
            "AUDITOR",
            "Audit Org"
        );

        ApiException ex = assertThrows(ApiException.class, () -> service.register(invalidRole));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void delegatesNormalizedBuyerRegistrationAndLoginToGateway() {
        when(gatewayProvider.getIfAvailable()).thenReturn(gateway);
        AuthService service = new AuthService(passwordEncoder, jwtService, gatewayProvider);

        var buyerRequest = new AuthDtos.RegisterRequest(
            "  Buyer Lead  ",
            "  Buyer@Example.Test ",
            "StrongPassword#2026",
            "buyer",
            "  Acme Procurement Authority  "
        );
        var savedSummary = new AuthDtos.UserSummary(
            10L,
            "Buyer Lead",
            "buyer@example.test",
            SecurityRoles.BUYER,
            "Acme Procurement Authority"
        );
        when(gateway.registerAccount(any(), any())).thenReturn(savedSummary);

        AuthDtos.UserSummary registered = service.register(buyerRequest);
        assertEquals(SecurityRoles.BUYER, registered.role());
        assertEquals("Acme Procurement Authority", registered.companyName());
        verify(gateway).registerAccount(
            argThat(req -> "buyer@example.test".equals(req.email())
                && SecurityRoles.BUYER.equals(req.role())
                && "Acme Procurement Authority".equals(req.companyName())),
            argThat(hash -> hash.startsWith("$2a$12$") || hash.startsWith("$2b$12$"))
        );

        when(gateway.authenticateAccount("buyer@example.test", "StrongPassword#2026")).thenReturn(savedSummary);
        AuthDtos.TokenResponse tokenResponse = service.login(
            new AuthDtos.LoginRequest("Buyer@Example.Test", "StrongPassword#2026")
        );
        assertEquals("Bearer", tokenResponse.tokenType());
        assertEquals(120L, tokenResponse.expiresInMinutes());
        assertNotNull(tokenResponse.token());
        assertEquals("buyer@example.test", jwtService.extractEmail(jwtService.verify(tokenResponse.token())));
    }

    @Test
    void failsExplicitlyWhenDatabaseGatewayIsUnavailable() {
        when(gatewayProvider.getIfAvailable()).thenReturn(null);
        AuthService service = new AuthService(passwordEncoder, jwtService, gatewayProvider);

        var buyerRequest = new AuthDtos.RegisterRequest(
            "Buyer Lead",
            "buyer@example.test",
            "StrongPassword#2026",
            SecurityRoles.BUYER,
            "Acme Procurement Authority"
        );
        ApiException registerEx = assertThrows(ApiException.class, () -> service.register(buyerRequest));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, registerEx.getStatus());

        ApiException loginEx = assertThrows(
            ApiException.class,
            () -> service.login(new AuthDtos.LoginRequest("buyer@example.test", "StrongPassword#2026"))
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, loginEx.getStatus());
    }

    @Test
    void logoutRequiresBearerTokenHeader() {
        AuthService service = new AuthService(passwordEncoder, jwtService, gatewayProvider);

        ApiException missing = assertThrows(ApiException.class, () -> service.logout(null));
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatus());

        ApiException nonBearer = assertThrows(ApiException.class, () -> service.logout("Basic abc123"));
        assertEquals(HttpStatus.BAD_REQUEST, nonBearer.getStatus());
    }
}
