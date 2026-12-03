package com.tenderhaat.auth;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.OrganizationRepository;
import com.tenderhaat.domain.repository.RoleRepository;
import com.tenderhaat.domain.repository.UserRepository;
import com.tenderhaat.dto.AuthDtos;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
public class JpaAuthAccountGateway implements AuthAccountGateway {

    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    public JpaAuthAccountGateway(
        UserRepository userRepository,
        OrganizationRepository organizationRepository,
        RoleRepository roleRepository,
        PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public AuthDtos.UserSummary registerAccount(AuthDtos.RegisterRequest normalizedRequest, String encodedPassword) {
        String roleName = SecurityRoles.assertSelfRegisterable(normalizedRequest.role());
        String email = normalizedRequest.email().trim().toLowerCase(Locale.ROOT);
        String orgName = normalizedRequest.companyName() == null ? "" : normalizedRequest.companyName().trim();
        if (orgName.length() < 2 || orgName.length() > 160) {
            throw ApiException.badRequest(
                "Organization or company name must be between 2 and 160 characters for Buyer and Seller accounts"
            );
        }

        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw ApiException.conflict("Email is already registered");
        }
        // Prevent joining an existing organization merely by submitting its name.
        if (organizationRepository.existsByNameIgnoreCase(orgName)) {
            throw ApiException.conflict("Organization name is already registered");
        }

        Role role = roleRepository.findByNameIgnoreCase(roleName)
            .orElseThrow(() -> new IllegalStateException("Canonical role is not seeded: " + roleName));
        OrgType orgType = SecurityRoles.BUYER.equals(roleName) ? OrgType.BUYER : OrgType.SUPPLIER;

        Organization organization = organizationRepository.saveAndFlush(new Organization(orgName, null, orgType));
        User user = new User(email, encodedPassword, normalizedRequest.fullName().trim(), organization, true);
        user.addRole(role);
        User saved = userRepository.saveAndFlush(user);

        return new AuthDtos.UserSummary(
            saved.getId(),
            saved.getFullName(),
            saved.getEmail(),
            role.getName(),
            organization.getName()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public AuthDtos.UserSummary authenticateAccount(String normalizedEmail, String rawPassword) {
        String email = normalizedEmail.trim().toLowerCase(Locale.ROOT);
        User user = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(email)
            .orElseThrow(() -> ApiException.unauthorized("Incorrect email or password"));

        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw ApiException.unauthorized("Incorrect email or password");
        }
        if (!user.isActive()) {
            throw ApiException.forbidden("Account is disabled");
        }

        String roleName = user.getRoles().stream()
            .map(Role::getName)
            .filter(SecurityRoles.ALL_ROLES::contains)
            .findFirst()
            .orElseThrow(() -> ApiException.forbidden("Account has no valid role"));

        String companyName = user.getOrganization() != null ? user.getOrganization().getName() : null;
        return new AuthDtos.UserSummary(user.getId(), user.getFullName(), user.getEmail(), roleName, companyName);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isAccountActive(String normalizedEmail) {
        if (normalizedEmail == null || normalizedEmail.isBlank()) {
            return false;
        }
        return userRepository.findByEmailIgnoreCase(normalizedEmail.trim().toLowerCase(Locale.ROOT))
            .map(User::isActive)
            .orElse(false);
    }
}
