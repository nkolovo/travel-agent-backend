package com.travelagent.app.dto;

import com.travelagent.app.models.User;
import com.travelagent.app.security.AccessGuard;

/** An account as the app shows it: never the password hash or the user's itineraries. */
public record UserDto(Long id, String username, String fullName, String email, String phoneNumber,
        String role, boolean active, java.util.List<String> countries) {

    public static UserDto from(User user) {
        return new UserDto(user.getId(), user.getUsername(), user.getFullName(), user.getEmail(),
                user.getPhoneNumber(), AccessGuard.roleOf(user), user.isEnabled(),
                user.getCountries() == null ? java.util.List.of()
                        : user.getCountries().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList());
    }
}
