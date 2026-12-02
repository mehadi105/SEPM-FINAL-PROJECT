package com.tenderhaat.unit;

import com.tenderhaat.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordEncoderTest {

    private final PasswordEncoder encoder = new SecurityConfig().passwordEncoder();

    @Test
    void configuresBcryptEncoderWithCostTwelve() {
        assertInstanceOf(BCryptPasswordEncoder.class, encoder);
        String hash = encoder.encode("StrongPassword#2026");

        assertTrue(hash.startsWith("$2a$12$") || hash.startsWith("$2b$12$"));
        assertNotEquals("StrongPassword#2026", hash);
    }

    @Test
    void usesUniqueSaltAndVerifiesPasswordMatches() {
        String raw = "TenderHaatSecurePass123!";
        String hashOne = encoder.encode(raw);
        String hashTwo = encoder.encode(raw);

        assertNotEquals(hashOne, hashTwo);
        assertTrue(encoder.matches(raw, hashOne));
        assertTrue(encoder.matches(raw, hashTwo));
        assertFalse(encoder.matches("WrongPassword123!", hashOne));
    }
}
