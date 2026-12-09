package com.travelagent.app.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.app.models.Role;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.RoleRepository;
import com.travelagent.app.repositories.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

class RoleMigrationTest {

    private final Map<String, Role> roles = new HashMap<>();
    private RoleRepository roleRepository;
    private UserRepository userRepository;
    private User chris;

    @BeforeEach
    void setUp() {
        roleRepository = mock(RoleRepository.class);
        userRepository = mock(UserRepository.class);
        when(roleRepository.findByName(any())).thenAnswer(inv -> Optional.ofNullable(roles.get(inv.<String>getArgument(0))));
        when(roleRepository.save(any())).thenAnswer(inv -> {
            Role role = inv.getArgument(0);
            roles.values().remove(role);
            roles.put(role.getName(), role);
            return role;
        });
        chris = new User();
        chris.setUsername("cleontopoulos");
        when(userRepository.findByUsername("cleontopoulos")).thenReturn(Optional.of(chris));
    }

    @Test
    void renamesOldRolesAndMakesChrisTheFirstManager() {
        Role agent = role("AGENT");
        Role admin = role("ADMIN");
        chris.setRole(agent);

        new RoleMigration(roleRepository, userRepository).run(null);

        assertEquals("PLANNER", agent.getName());
        assertEquals("DEVELOPER", admin.getName());
        assertEquals("MANAGER", chris.getRole().getName());
        verify(userRepository).save(chris);
    }

    @Test
    void laterRunsLeaveRoleChangesAlone() {
        role("PLANNER");
        role("DEVELOPER");
        role("MANAGER");
        Role planner = roles.get("PLANNER");
        chris.setRole(planner);

        new RoleMigration(roleRepository, userRepository).run(null);

        assertEquals(planner, chris.getRole());
        verify(userRepository, never()).save(any());
        assertEquals(3, roles.size());
    }

    @Test
    void movesAccountsWhenBothOldAndNewRolesExist() {
        Role agent = role("AGENT");
        Role planner = role("PLANNER");
        role("ADMIN");

        new RoleMigration(roleRepository, userRepository).run(null);

        verify(roleRepository).moveUsers(agent, planner);
        assertEquals("DEVELOPER", roles.get("DEVELOPER").getName());
    }

    private Role role(String name) {
        Role role = new Role();
        role.setName(name);
        roles.put(name, role);
        return role;
    }
}
