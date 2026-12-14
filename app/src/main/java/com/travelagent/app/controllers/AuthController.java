package com.travelagent.app.controllers;

import com.travelagent.app.models.User;
import com.travelagent.app.models.Role;
import com.travelagent.app.services.RoleService;
import com.travelagent.app.services.UserService;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.JwtUtil;
import com.travelagent.app.security.Roles;
import com.travelagent.app.security.TemporaryPasswords;
import com.travelagent.app.security.TokenRevocation;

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
    private final TokenRevocation tokenRevocation;

    public AuthController(UserService userService, RoleService roleService, JwtUtil jwtUtil,
            PasswordEncoder passwordEncoder, AccessGuard accessGuard, TokenRevocation tokenRevocation) {
        this.userService = userService;
        this.roleService = roleService;
        this.jwtUtil = jwtUtil;
        this.passwordEncoder = passwordEncoder;
        this.accessGuard = accessGuard;
        this.tokenRevocation = tokenRevocation;
    }

    /**
     * Creates an account. Takes username, plus optional fullName, email, phoneNumber, countries
     * and role (default PLANNER). Nobody can create a role at or above their own, except
     * Developers. The system generates a temporary password, returned once as
     * temporaryPassword for the manager to share; the new user must replace it at first sign-in.
     */
    @PostMapping("/register")
    public Map<String, String> register(@RequestBody Map<String, Object> request) {
        String username = text(request, "username");
        requireNonBlank(username, "username");
        String password = TemporaryPasswords.generate();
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
        user.setMustChangePassword(true);
        Role role = roleService.findByName(roleName);
        user.setRole(role);
        userService.saveUser(user);

        return Map.of("username", user.getUsername(), "temporaryPassword", password);
    }

    /**
     * Resets an account's password to a new temporary one, returned once as temporaryPassword.
     * The user must choose their own at their next sign-in.
     */
    @PostMapping("/update")
    public Map<String, String> update(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        requireNonBlank(username, "username");
        User user = userService.getUserByUsername(username);
        accessGuard.requireCanManageAccount(user);
        String password = TemporaryPasswords.generate();
        // Store the hash; login compares against BCrypt, so a plain-text password would lock the user out
        user.setPassword(passwordEncoder.encode(password));
        user.setMustChangePassword(true);
        userService.saveUser(user);
        return Map.of("username", user.getUsername(), "temporaryPassword", password);
    }

    /** Shortest password a user may choose. */
    static final int MIN_PASSWORD_LENGTH = 8;

    /**
     * Lets a user choose their own password, proving who they are with the current one (the
     * temporary password at first sign-in). Open without a session, since a user who must
     * change their password isn't given one until they do.
     */
    @PostMapping("/change-password")
    public Map<String, String> changePassword(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        String currentPassword = request.get("currentPassword");
        String newPassword = request.get("newPassword");
        User user = username == null ? null : userService.findByUsername(username).orElse(null);
        if (user == null || currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPassword())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
        if (!user.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account has been deactivated");
        }
        if (newPassword == null || newPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose a password of at least " + MIN_PASSWORD_LENGTH + " characters");
        }
        if (newPassword.equals(currentPassword)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a different password from the temporary one");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        userService.saveUser(user);
        return Map.of("message", "Password changed");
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

        if (Boolean.TRUE.equals(dbUser.getMustChangePassword())) {
            // No session yet: the login screen asks for a new password and signs in again
            return Map.of("mustChangePassword", "true", "username", dbUser.getUsername());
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
    public ResponseEntity<?> logout(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        // Sign-in tokens are stateless JWTs, so record this one as revoked: the auth filter
        // refuses it from now on. Public, so a missing or expired token still logs out cleanly.
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            tokenRevocation.revoke(authHeader.substring(7));
        }
        return ResponseEntity.ok().body("Logged out successfully.");
    }
}
