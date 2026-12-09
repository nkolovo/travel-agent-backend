package com.travelagent.app.controllers;

import com.travelagent.app.models.User;
import com.travelagent.app.models.Role;
import com.travelagent.app.services.RoleService;
import com.travelagent.app.services.UserService;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.JwtUtil;
import com.travelagent.app.security.Roles;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;

/**
 * Sign-in plus account management. Managers can add Planners and reset or change Planner
 * accounts; Developers can do that for every role. Only Developers delete accounts.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserService userService;
    private final RoleService roleService;
    private final JwtUtil jwtUtil;
    private final PasswordEncoder passwordEncoder;
    private final AccessGuard accessGuard;

    public AuthController(UserService userService, RoleService roleService, JwtUtil jwtUtil,
            PasswordEncoder passwordEncoder, AccessGuard accessGuard) {
        this.userService = userService;
        this.roleService = roleService;
        this.jwtUtil = jwtUtil;
        this.passwordEncoder = passwordEncoder;
        this.accessGuard = accessGuard;
    }

    /**
     * Creates an account. Takes username and password, plus optional fullName, email,
     * phoneNumber and role (default PLANNER). Nobody can create a role at or above their own,
     * except Developers.
     */
    @PostMapping("/register")
    public String register(@RequestBody Map<String, Object> request) {
        String username = text(request, "username");
        String password = text(request, "password");
        requireNonBlank(username, "username");
        requireNonBlank(password, "password");
        String roleName = Roles.normalize(request.get("role") == null ? Roles.PLANNER : text(request, "role"));
        accessGuard.requireCanAssignRole(roleName);
        if (userService.findByUsername(username.trim()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That username is taken");
        }

        User user = new User();
        user.setUsername(username.trim());
        user.setPassword(passwordEncoder.encode(password));
        user.setFullName(blankToNull(text(request, "fullName")));
        user.setEmail(blankToNull(text(request, "email")));
        user.setPhoneNumber(blankToNull(text(request, "phoneNumber")));
        user.setCountries(countriesFrom(request.get("countries")));
        user.setActive(true);
        Role role = roleService.findByName(roleName);
        user.setRole(role);
        userService.saveUser(user);

        return "User registered successfully!";
    }

    /** Resets an account's password. */
    @PostMapping("/update")
    public String update(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        String password = request.get("password");
        requireNonBlank(password, "password");
        User user = userService.getUserByUsername(username);
        accessGuard.requireCanManageAccount(user);
        // Store the hash; login compares against BCrypt, so a plain-text password would lock the user out
        user.setPassword(passwordEncoder.encode(password));
        userService.saveUser(user);
        return "User password updated successfully!";
    }

    private static void requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        }
    }

    private static String text(Map<String, Object> request, String key) {
        Object value = request.get(key);
        return value == null ? null : value.toString();
    }

    /** Reads a JSON list of country names into a set, trimming and dropping blanks. */
    static java.util.Set<String> countriesFrom(Object value) {
        java.util.Set<String> countries = new java.util.HashSet<>();
        if (value instanceof java.util.Collection<?> list) {
            for (Object country : list) {
                if (country != null && !country.toString().isBlank()) {
                    countries.add(country.toString().trim());
                }
            }
        } else if (value != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "countries must be a list");
        }
        return countries;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Permanently deletes an account (Developers only). Refused while the account still has
     * itineraries, because deleting a user deletes their itineraries with it: reassign them,
     * or deactivate the account instead.
     */
    @PostMapping("/delete")
    public String delete(@RequestBody String username) {
        accessGuard.requireDeveloper();
        User target = userService.getUserByUsername(username.trim());
        if (target.getUsername().equals(accessGuard.currentUser().getUsername())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't delete your own account");
        }
        if (target.getItineraries() != null && !target.getItineraries().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This account still has itineraries. Reassign them or deactivate the account instead.");
        }
        userService.deleteUser(target.getUsername());
        return "User deleted.";
    }

    @PostMapping("/login")
    public Map<String, String> login(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        String password = request.get("password");
        User dbUser = username == null ? null : userService.findByUsername(username).orElse(null);

        if (dbUser == null || password == null || !passwordEncoder.matches(password, dbUser.getPassword())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
        if (!dbUser.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account has been deactivated");
        }

        String roleName = AccessGuard.roleOf(dbUser);
        String token = jwtUtil.generateToken(dbUser.getUsername(), roleName);
        // HashMap, not Map.of: new accounts may not have an email or phone yet
        Map<String, String> response = new HashMap<>();
        response.put("token", token);
        response.put("role", roleName);
        response.put("username", dbUser.getUsername());
        response.put("email", dbUser.getEmail());
        response.put("fullName", dbUser.getFullName());
        response.put("phoneNumber", dbUser.getPhoneNumber());
        return response;
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout() {
        // JWT doesn't require any server-side token invalidation since it's stateless.
        // Just return a success message to the client indicating a successful logout.
        // Handle the logout from the client.
        return ResponseEntity.ok().body("Logged out successfully.");
    }
}
