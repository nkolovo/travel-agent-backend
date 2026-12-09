package com.travelagent.app.repositories;

import com.travelagent.app.models.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RoleRepository extends JpaRepository<Role, Long> {
    Optional<Role> findByName(String name);

    /** Moves every account from one role to another; returns how many moved. */
    @Modifying
    @Query("UPDATE User u SET u.role = :to WHERE u.role = :from")
    int moveUsers(@Param("from") Role from, @Param("to") Role to);
}
