package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.Role;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RoleRepository extends JpaRepository<Role, Long> {
    Optional<Role> findByName(String name);

    Optional<Role> findByNameIgnoreCase(String name);
}
