package com.tenderhaat.config;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.RoleRepository;
import com.tenderhaat.domain.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final int MIN_ADMIN_PASSWORD_LENGTH = 12;

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final String adminEmail;
    private final String adminPassword;

    public AdminBootstrap(
        UserRepository userRepository,
        RoleRepository roleRepository,
        PasswordEncoder passwordEncoder,
        @Value("${app.bootstrap.admin.email:${BOOTSTRAP_ADMIN_EMAIL:}}") String adminEmail,
        @Value("${app.bootstrap.admin.password:${BOOTSTRAP_ADMIN_PASSWORD:}}") String adminPassword
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.adminEmail = adminEmail == null ? "" : adminEmail;
        this.adminPassword = adminPassword == null ? "" : adminPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        boolean emailBlank = adminEmail.isBlank();
        boolean passwordBlank = adminPassword.isBlank();
        if (emailBlank && passwordBlank) {
            return;
        }
        if (emailBlank || passwordBlank || adminPassword.length() < MIN_ADMIN_PASSWORD_LENGTH) {
            throw new IllegalStateException(
                "For admin bootstrap set both BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD (at least 12 characters)"
            );
        }

        String normalizedEmail = adminEmail.trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            return;
        }

        Role adminRole = roleRepository.findByName(SecurityRoles.ADMIN)
            .orElseThrow(() -> new IllegalStateException("Canonical ADMIN role is not seeded"));

        User admin = new User(
            normalizedEmail,
            passwordEncoder.encode(adminPassword),
            "TenderHaat Administrator",
            null,
            true
        );
        admin.addRole(adminRole);
        userRepository.saveAndFlush(admin);
    }
}
