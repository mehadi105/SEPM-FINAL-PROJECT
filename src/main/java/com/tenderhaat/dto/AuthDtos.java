package com.tenderhaat.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
        @NotBlank(message = "Full name is required")
        @Size(min = 2, max = 120, message = "Full name must be between 2 and 120 characters")
        String fullName,

        @NotBlank(message = "Email is required")
        @Email(message = "Email must be valid")
        @Size(max = 180, message = "Email must not exceed 180 characters")
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 12, max = 128, message = "Password must be between 12 and 128 characters")
        String password,

        @NotBlank(message = "Role is required")
        String role,

        @Size(max = 160, message = "Company name must not exceed 160 characters")
        String companyName
    ) {}

    public record LoginRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Email must be valid")
        String email,

        @NotBlank(message = "Password is required")
        String password
    ) {}

    public record UserSummary(
        Long id,
        String fullName,
        String email,
        String role,
        String companyName
    ) {}

    public record TokenResponse(
        String token,
        String tokenType,
        long expiresInMinutes,
        UserSummary user
    ) {}

    public record PrincipalView(
        String email,
        String role,
        List<String> authorities,
        boolean authenticated
    ) {}
}
