package com.tenderhaat.unit;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.config.AdminBootstrap;
import com.tenderhaat.config.SecurityConfig;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.RoleRepository;
import com.tenderhaat.domain.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminBootstrapTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoleRepository roleRepository;

    private final PasswordEncoder passwordEncoder = new SecurityConfig().passwordEncoder();

    @Test
    void doesNothingWhenBootstrapEnvVariablesAreUnset() {
        var bootstrap = new AdminBootstrap(userRepository, roleRepository, passwordEncoder, "", "");
        bootstrap.run(new DefaultApplicationArguments());
        verifyNoInteractions(userRepository, roleRepository);
    }

    @Test
    void failsFastOnIncompleteOrWeakBootstrapCredentials() {
        var missingEmail = new AdminBootstrap(
            userRepository, roleRepository, passwordEncoder, "", "StrongAdminPass#2026"
        );
        assertThrows(IllegalStateException.class, () -> missingEmail.run(new DefaultApplicationArguments()));

        var shortPassword = new AdminBootstrap(
            userRepository, roleRepository, passwordEncoder, "admin@tenderhaat.test", "short-pass"
        );
        assertThrows(IllegalStateException.class, () -> shortPassword.run(new DefaultApplicationArguments()));
    }

    @Test
    void createsEncodedAdminOnceWhenConfigured() {
        when(userRepository.existsByEmailIgnoreCase("admin@tenderhaat.test")).thenReturn(false);
        when(roleRepository.findByName(SecurityRoles.ADMIN)).thenReturn(Optional.of(new Role(SecurityRoles.ADMIN)));

        var bootstrap = new AdminBootstrap(
            userRepository, roleRepository, passwordEncoder, "  Admin@TenderHaat.Test ", "StrongAdminPass#2026"
        );
        bootstrap.run(new DefaultApplicationArguments());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(captor.capture());
        User saved = captor.getValue();
        assertEquals("admin@tenderhaat.test", saved.getEmail());
        assertNull(saved.getOrganization());
        assertTrue(saved.isActive());
        assertTrue(passwordEncoder.matches("StrongAdminPass#2026", saved.getPasswordHash()));
        assertTrue(saved.getRoles().stream().anyMatch(r -> SecurityRoles.ADMIN.equals(r.getName())));
    }
}
