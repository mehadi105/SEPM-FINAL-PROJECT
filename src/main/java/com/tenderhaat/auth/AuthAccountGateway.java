package com.tenderhaat.auth;

import com.tenderhaat.dto.AuthDtos;

/**
 * Persistence boundary for user account creation, credential verification, and active-account checks.
 */
public interface AuthAccountGateway {
    AuthDtos.UserSummary registerAccount(AuthDtos.RegisterRequest normalizedRequest, String encodedPassword);

    AuthDtos.UserSummary authenticateAccount(String normalizedEmail, String rawPassword);

    default boolean isAccountActive(String normalizedEmail) {
        return true;
    }
}
