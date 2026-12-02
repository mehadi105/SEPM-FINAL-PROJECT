package com.tenderhaat.auth;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.dto.AuthDtos;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class AuthService {
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthAccountGateway accountGateway;

    public AuthService(
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        ObjectProvider<AuthAccountGateway> accountGatewayProvider
    ) {
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.accountGateway = accountGatewayProvider.getIfAvailable();
    }

    public AuthDtos.UserSummary register(AuthDtos.RegisterRequest request) {
        String role = SecurityRoles.assertSelfRegisterable(request.role());
        if (SecurityRoles.SELLER.equals(role) && (request.companyName() == null || request.companyName().isBlank())) {
            throw ApiException.badRequest("Suppliers must specify a company name");
        }
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        String trimmedName = request.fullName().trim();
        String trimmedCompany = request.companyName() == null ? null : request.companyName().trim();
        if (trimmedCompany != null && trimmedCompany.isEmpty()) {
            trimmedCompany = null;
        }
        AuthDtos.RegisterRequest normalized = new AuthDtos.RegisterRequest(
            trimmedName,
            normalizedEmail,
            request.password(),
            role,
            trimmedCompany
        );
        if (accountGateway == null) {
            throw ApiException.serviceUnavailable("Account persistence is blocked pending database implementation");
        }
        String encodedPassword = passwordEncoder.encode(request.password());
        return accountGateway.registerAccount(normalized, encodedPassword);
    }

    public AuthDtos.TokenResponse login(AuthDtos.LoginRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (accountGateway == null) {
            throw ApiException.serviceUnavailable("Credential authentication is blocked pending database implementation");
        }
        AuthDtos.UserSummary user = accountGateway.authenticateAccount(normalizedEmail, request.password());
        String token = jwtService.issue(user.email(), user.role(), user.id());
        return new AuthDtos.TokenResponse(token, "Bearer", jwtService.getExpiryMinutes(), user);
    }

    public void logout(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            throw ApiException.badRequest("Bearer token required");
        }
        String token = authorizationHeader.substring(7).trim();
        if (token.isEmpty()) {
            throw ApiException.badRequest("Bearer token required");
        }
        jwtService.revoke(token);
    }

    public AuthDtos.PrincipalView currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
            || "anonymousUser".equals(authentication.getPrincipal())) {
            throw ApiException.unauthorized("Authentication required");
        }
        List<String> authorities = authentication.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .sorted()
            .toList();
        String role = authorities.stream()
            .filter(auth -> auth.startsWith(SecurityRoles.ROLE_PREFIX))
            .map(auth -> auth.substring(SecurityRoles.ROLE_PREFIX.length()))
            .findFirst()
            .orElse("");
        return new AuthDtos.PrincipalView(authentication.getName(), role, authorities, true);
    }
}
