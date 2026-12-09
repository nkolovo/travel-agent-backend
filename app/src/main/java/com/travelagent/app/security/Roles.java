package com.travelagent.app.security;

import java.util.List;
import java.util.Map;

/**
 * The three account roles, lowest to highest. A Planner works on their own itineraries,
 * a Manager oversees every planner's work and manages Planner accounts, and a Developer
 * can do everything, including managing Managers and Developers.
 */
public final class Roles {

    public static final String PLANNER = "PLANNER";
    public static final String MANAGER = "MANAGER";
    public static final String DEVELOPER = "DEVELOPER";

    /** Every role, lowest rank first. */
    public static final List<String> ALL = List.of(PLANNER, MANAGER, DEVELOPER);

    /** Role names used before the three-role system, and what they became. */
    public static final Map<String, String> LEGACY = Map.of(
            "AGENT", PLANNER,
            "ADMIN", DEVELOPER);

    private Roles() {
    }

    /** Upper-cases a role name and maps a legacy name to its new one; null stays null. */
    public static String normalize(String role) {
        if (role == null) {
            return null;
        }
        String upper = role.trim().toUpperCase();
        return LEGACY.getOrDefault(upper, upper);
    }

    public static boolean isValid(String role) {
        return ALL.contains(normalize(role));
    }

    /** 0 for Planner, 1 for Manager, 2 for Developer; -1 for an unknown role. */
    public static int rank(String role) {
        return ALL.indexOf(normalize(role));
    }

    public static boolean atLeast(String role, String minimum) {
        int rank = rank(role);
        return rank >= 0 && rank >= rank(minimum);
    }
}
