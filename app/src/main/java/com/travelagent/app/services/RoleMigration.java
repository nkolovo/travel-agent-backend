package com.travelagent.app.services;

import com.travelagent.app.models.Role;
import com.travelagent.app.repositories.RoleRepository;
import com.travelagent.app.repositories.UserRepository;
import com.travelagent.app.security.Roles;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;

/**
 * Moves accounts from the old two roles to the three-role system at startup: AGENT becomes
 * PLANNER, ADMIN becomes DEVELOPER, and the MANAGER role is created. The first time MANAGER
 * is created, Chris's account (cleontopoulos) is moved into it, since he was the one
 * non-admin allowed to delete itineraries. Safe on every start: once the roles exist and
 * no account has an old role there is nothing left to change, and a later role change made in
 * the app is never undone.
 */
@Component
@Order(1)
public class RoleMigration implements ApplicationRunner {

    static final String FIRST_MANAGER_USERNAME = "cleontopoulos";

    private static final Logger log = LoggerFactory.getLogger(RoleMigration.class);

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;

    public RoleMigration(RoleRepository roleRepository, UserRepository userRepository) {
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (Map.Entry<String, String> legacy : Roles.LEGACY.entrySet()) {
            replaceLegacyRole(legacy.getKey(), legacy.getValue());
        }
        boolean managerIsNew = roleRepository.findByName(Roles.MANAGER).isEmpty();
        Role manager = findOrCreate(Roles.MANAGER);
        if (managerIsNew) {
            userRepository.findByUsername(FIRST_MANAGER_USERNAME).ifPresent(user -> {
                user.setRole(manager);
                userRepository.save(user);
                log.info("Made {} a {}", FIRST_MANAGER_USERNAME, Roles.MANAGER);
            });
        }
    }

    private void replaceLegacyRole(String oldName, String newName) {
        Optional<Role> old = roleRepository.findByName(oldName);
        Optional<Role> current = roleRepository.findByName(newName);
        if (old.isEmpty()) {
            findOrCreate(newName);
        } else if (current.isEmpty()) {
            Role role = old.get();
            role.setName(newName);
            roleRepository.save(role);
            log.info("Renamed role {} to {}", oldName, newName);
        } else {
            // Both exist (e.g. someone added the new role by hand): move the accounts across.
            // The empty old role is left in place, since deleting a role cascades to its users.
            int moved = roleRepository.moveUsers(old.get(), current.get());
            if (moved > 0) {
                log.info("Moved {} accounts from role {} to {}", moved, oldName, newName);
            }
        }
    }

    private Role findOrCreate(String name) {
        return roleRepository.findByName(name).orElseGet(() -> {
            Role role = new Role();
            role.setName(name);
            log.info("Created role {}", name);
            return roleRepository.save(role);
        });
    }
}
