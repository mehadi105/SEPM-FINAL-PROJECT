package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmailIgnoreCase(String email);

    @EntityGraph(attributePaths = {"roles", "organization"})
    Optional<User> findWithRolesAndOrganizationByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);
}
