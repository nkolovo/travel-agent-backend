package com.travelagent.app.controllers;

import com.travelagent.app.dto.UserDto;
import com.travelagent.app.models.User;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.Roles;
import com.travelagent.app.services.RoleService;
import com.travelagent.app.services.UserService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Accounts. /me is open to everyone signed in; the rest is for Managers and Developers
 * (SecurityConfig), and changes follow AccessGuard's rank rule.
 */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final RoleService roleService;
    private final AccessGuard accessGuard;

    public UserController(UserService userService, RoleService roleService, AccessGuard accessGuard) {
        this.userService = userService;
        this.roleService = roleService;
        this.accessGuard = accessGuard;
    }

    /** The signed-in account: name, contact details and current role. */
    @GetMapping("/me")
    public UserDto me() {
        return UserDto.from(userService.getUserByUsername(accessGuard.currentUser().getUsername()));
    }

    @GetMapping
    public List<UserDto> getAllUsers() {
        return userService.getAllUsers().stream()
                .sorted(Comparator.comparing(User::getUsername, String.CASE_INSENSITIVE_ORDER))
                .map(UserDto::from)
                .toList();
    }

    @GetMapping("/{id}")
    public UserDto getUserById(@PathVariable Long id) {
        return UserDto.from(userService.getUserById(id));
    }

    @GetMapping("/username/{username}")
    public UserDto getUserByUsername(@PathVariable String username) {
        return UserDto.from(userService.getUserByUsername(username));
    }

    /** Changes an account's role. Body: {"role": "PLANNER" | "MANAGER" | "DEVELOPER"}. */
    @PatchMapping("/{username}/role")
    public UserDto changeRole(@PathVariable String username, @RequestBody Map<String, String> body) {
        User target = userService.getUserByUsername(username);
        requireNotSelf(target, "change your own role");
        accessGuard.requireCanManageAccount(target);
        String role = Roles.normalize(body.get("role"));
        accessGuard.requireCanAssignRole(role);
        target.setRole(roleService.findByName(role));
        return UserDto.from(userService.saveUser(target));
    }

    /**
     * Activates or deactivates an account. Body: {"active": true | false}. A deactivated
     * account can't sign in, and any session it has open stops working at once.
     */
    @PatchMapping("/{username}/active")
    public UserDto setActive(@PathVariable String username, @RequestBody Map<String, Object> body) {
        if (!(body.get("active") instanceof Boolean active)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "active must be true or false");
        }
        User target = userService.getUserByUsername(username);
        requireNotSelf(target, "deactivate your own account");
        accessGuard.requireCanManageAccount(target);
        target.setActive(active);
        return UserDto.from(userService.saveUser(target));
    }

    /**
     * Sets the countries a planner covers. Body: {"countries": ["Croatia", "Italy"]}.
     * They then see the items, suppliers and Templates tagged with those countries.
     */
    @PatchMapping("/{username}/countries")
    public UserDto setCountries(@PathVariable String username, @RequestBody Map<String, Object> body) {
        User target = userService.getUserByUsername(username);
        if (!target.getUsername().equals(accessGuard.currentUser().getUsername())) {
            accessGuard.requireCanManageAccount(target);
        }
        if (Roles.atLeast(AccessGuard.roleOf(target), Roles.MANAGER)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Managers and Developers already cover every country");
        }
        target.setCountries(AuthController.countriesFrom(body.get("countries")));
        return UserDto.from(userService.saveUser(target));
    }

    /** Updates an account's name and contact details (the planner card on PDFs uses them). */
    @PatchMapping("/{username}")
    public UserDto updateProfile(@PathVariable String username, @RequestBody Map<String, String> body) {
        User target = userService.getUserByUsername(username);
        if (!target.getUsername().equals(accessGuard.currentUser().getUsername())) {
            accessGuard.requireCanManageAccount(target);
        }
        if (body.containsKey("fullName")) target.setFullName(blankToNull(body.get("fullName")));
        if (body.containsKey("email")) target.setEmail(blankToNull(body.get("email")));
        if (body.containsKey("phoneNumber")) target.setPhoneNumber(blankToNull(body.get("phoneNumber")));
        return UserDto.from(userService.saveUser(target));
    }

    private void requireNotSelf(User target, String action) {
        if (target.getUsername().equals(accessGuard.currentUser().getUsername())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't " + action);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
