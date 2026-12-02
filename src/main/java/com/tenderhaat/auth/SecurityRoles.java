package com.tenderhaat.auth;

import com.tenderhaat.common.ApiException;

import java.util.Locale;
import java.util.Set;

/**
 * Canonical role constants and registration policy independent of the persistence Role enum.
 */
public final class SecurityRoles {
    public static final String ADMIN = "ADMIN";
    public static final String BUYER = "BUYER";
    public static final String SELLER = "SELLER";

    public static final String ROLE_PREFIX = "ROLE_";
    public static final String ROLE_ADMIN = ROLE_PREFIX + ADMIN;
    public static final String ROLE_BUYER = ROLE_PREFIX + BUYER;
    public static final String ROLE_SELLER = ROLE_PREFIX + SELLER;

    public static final Set<String> ALL_ROLES = Set.of(ADMIN, BUYER, SELLER);
    public static final Set<String> SELF_REGISTERABLE_ROLES = Set.of(BUYER, SELLER);

    private SecurityRoles() {}

    public static String normalizeAndValidate(String role) {
        if (role == null || role.isBlank()) {
            throw ApiException.badRequest("Role is required");
        }
        String normalized = role.trim().toUpperCase(Locale.ROOT);
        if (!ALL_ROLES.contains(normalized)) {
            throw ApiException.badRequest("Unsupported role: must be ADMIN, BUYER, or SELLER");
        }
        return normalized;
    }

    public static String assertSelfRegisterable(String role) {
        String normalized = normalizeAndValidate(role);
        if (ADMIN.equals(normalized)) {
            throw ApiException.forbidden("Administrator self-registration is disabled");
        }
        return normalized;
    }
}
