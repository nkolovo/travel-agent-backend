package com.travelagent.app.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelagent.app.models.Itinerary;
import com.travelagent.app.models.Role;
import com.travelagent.app.models.User;

import org.junit.jupiter.api.Test;

class AccessGuardTest {

    private final User planner = user("anna", "PLANNER");
    private final User manager = user("chris", "MANAGER");
    private final User developer = user("nik", "DEVELOPER");

    @Test
    void nobodyHandsOutARoleAtOrAboveTheirOwnExceptDevelopers() {
        assertFalse(AccessGuard.canAssignRole(planner, "PLANNER"));
        assertTrue(AccessGuard.canAssignRole(manager, "PLANNER"));
        assertFalse(AccessGuard.canAssignRole(manager, "MANAGER"));
        assertFalse(AccessGuard.canAssignRole(manager, "DEVELOPER"));
        assertTrue(AccessGuard.canAssignRole(developer, "MANAGER"));
        assertTrue(AccessGuard.canAssignRole(developer, "DEVELOPER"));
        assertFalse(AccessGuard.canAssignRole(developer, "OWNER"));
    }

    @Test
    void managersOnlyChangePlannerAccounts() {
        assertTrue(AccessGuard.canManageAccount(manager, planner));
        assertFalse(AccessGuard.canManageAccount(manager, user("other", "MANAGER")));
        assertFalse(AccessGuard.canManageAccount(manager, developer));
        assertFalse(AccessGuard.canManageAccount(planner, user("ben", "PLANNER")));
        assertTrue(AccessGuard.canManageAccount(developer, manager));
    }

    @Test
    void legacyRoleNamesCountAsTheirNewRoles() {
        assertTrue(AccessGuard.canManageAccount(user("old", "ADMIN"), manager));
        assertFalse(AccessGuard.canAssignRole(user("old", "AGENT"), "PLANNER"));
    }

    @Test
    void ownershipFollowsTheAssignedPlanner() {
        Itinerary itinerary = new Itinerary();
        itinerary.setAgent("anna");
        assertTrue(AccessGuard.owns(planner, itinerary));
        assertFalse(AccessGuard.owns(user("ben", "PLANNER"), itinerary));
        assertTrue(AccessGuard.canSee(manager, itinerary));
        assertFalse(AccessGuard.canSee(user("ben", "PLANNER"), itinerary));
    }

    private static User user(String username, String roleName) {
        Role role = new Role();
        role.setName(roleName);
        User user = new User();
        user.setUsername(username);
        user.setRole(role);
        return user;
    }
}
