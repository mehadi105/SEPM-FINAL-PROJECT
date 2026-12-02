package com.tenderhaat.auth;

import com.tenderhaat.dto.AuthDtos;

/**
 * Persistence boundary for user account creation and credential verification.
 * To be implemented once User/Role entities and UserRepository are delivered by the database layer.
 */
public interface AuthAccountGateway {
    AuthDtos.UserSummary registerAccount(AuthDtos.RegisterRequest normalizedRequest, String encodedPassword);

    AuthDtos.UserSummary authenticateAccount(String normalizedEmail, String rawPassword);
}
