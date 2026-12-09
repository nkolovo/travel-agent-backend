package com.travelagent.app.security;

import com.travelagent.app.models.Date;
import com.travelagent.app.models.DateItem;
import com.travelagent.app.models.Itinerary;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.DateRepository;
import com.travelagent.app.repositories.ItineraryRepository;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Server-side permission checks shared by the controllers. Planners may only reach their own
 * itineraries (and the days, items and travelers in them); Managers and Developers reach all.
 * Account changes follow one rule: nobody can act on an account, or hand out a role, at or
 * above their own rank, except Developers, who can do both.
 */
@Component
public class AccessGuard {

    private final ItineraryRepository itineraryRepository;
    private final DateRepository dateRepository;
    private final DateItemRepository dateItemRepository;

    public AccessGuard(ItineraryRepository itineraryRepository, DateRepository dateRepository,
            DateItemRepository dateItemRepository) {
        this.itineraryRepository = itineraryRepository;
        this.dateRepository = dateRepository;
        this.dateItemRepository = dateItemRepository;
    }

    /** The signed-in user; 401 when there is none. */
    public User currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof User user) {
            return user;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Not signed in");
    }

    public static String roleOf(User user) {
        return user == null || user.getRole() == null ? null : Roles.normalize(user.getRole().getName());
    }

    /** True for Managers and Developers. */
    public boolean isManager() {
        return Roles.atLeast(roleOf(currentUser()), Roles.MANAGER);
    }

    public void requireManager() {
        if (!isManager()) {
            throw forbidden("Only managers can do this");
        }
    }

    public void requireDeveloper() {
        if (!Roles.DEVELOPER.equals(roleOf(currentUser()))) {
            throw forbidden("Only developers can do this");
        }
    }

    /** Whether this user planned the itinerary (it is assigned to them). */
    public static boolean owns(User user, Itinerary itinerary) {
        if (user == null || itinerary == null) {
            return false;
        }
        User owner = itinerary.getUser();
        if (owner != null && owner.getId() != null && owner.getId().equals(user.getId())) {
            return true;
        }
        if (owner != null && owner.getUsername() != null && owner.getUsername().equalsIgnoreCase(user.getUsername())) {
            return true;
        }
        return itinerary.getAgent() != null && itinerary.getAgent().equalsIgnoreCase(user.getUsername());
    }

    public static boolean canSee(User user, Itinerary itinerary) {
        return Roles.atLeast(roleOf(user), Roles.MANAGER) || owns(user, itinerary);
    }

    /** Whether the user may see an itinerary that is assigned to this username. */
    public static boolean canSeeAgent(User user, String agentUsername) {
        return Roles.atLeast(roleOf(user), Roles.MANAGER)
                || (agentUsername != null && agentUsername.equalsIgnoreCase(user.getUsername()));
    }

    /** Loads the itinerary, or 404 when missing and 403 when it belongs to another planner. */
    public Itinerary requireItinerary(Long itineraryId) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Itinerary not found"));
        if (!canSee(currentUser(), itinerary)) {
            throw forbidden("This itinerary belongs to another planner");
        }
        return itinerary;
    }

    /** Checks access to the itinerary a day belongs to. */
    public Date requireDate(Long dateId) {
        Date date = dateRepository.findById(dateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Day not found"));
        requireItinerary(date.getItinerary().getId());
        return date;
    }

    /** Checks access to the itinerary an item on a day belongs to. */
    public DateItem requireDateItem(Long dateItemId) {
        DateItem dateItem = dateItemRepository.findById(dateItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found"));
        requireItinerary(dateItem.getDate().getItinerary().getId());
        return dateItem;
    }

    /** Whether this user added the item or supplier (createdBy is a username). */
    public static boolean isCreator(User user, String createdBy) {
        return user != null && createdBy != null && createdBy.equalsIgnoreCase(user.getUsername());
    }

    /** Whether one of the planner's countries matches (case-insensitive). Managers cover all. */
    public static boolean coversCountry(User user, String country) {
        if (Roles.atLeast(roleOf(user), Roles.MANAGER)) {
            return true;
        }
        if (user == null || user.getCountries() == null || country == null) {
            return false;
        }
        String wanted = country.trim();
        return user.getCountries().stream().anyMatch(c -> c != null && c.trim().equalsIgnoreCase(wanted));
    }

    /**
     * Whether this user only works in the countries assigned to them: every Planner. Managers
     * and Developers work in all countries. A planner with no countries assigned sees none
     * until a manager assigns some on the Team page.
     */
    public static boolean limitedToCountries(User user) {
        return !Roles.atLeast(roleOf(user), Roles.MANAGER);
    }

    /** Whether this country is one the user may pick (for items, locations and suppliers). */
    public static boolean canUseCountry(User user, String country) {
        return !limitedToCountries(user) || coversCountry(user, country);
    }

    /**
     * Items and suppliers are shared by country: a planner sees every one tagged with a
     * country they cover (their own included) and untagged ones, which name no country.
     * Even their own items in other countries stay hidden, so a planner only ever sees
     * their permitted countries.
     */
    public static boolean canSeeShared(User user, String country, String createdBy) {
        return country == null || country.isBlank() || coversCountry(user, country);
    }

    /** Only whoever added an item or supplier, or a Manager or Developer, may change or remove it. */
    public static boolean canEditShared(User user, String createdBy) {
        return Roles.atLeast(roleOf(user), Roles.MANAGER) || isCreator(user, createdBy);
    }

    /** A Template is visible to planners who cover every country its activities are in (none tagged = owner and managers only). */
    public static boolean canSeeTemplate(User user, java.util.Collection<String> templateCountries) {
        if (Roles.atLeast(roleOf(user), Roles.MANAGER)) {
            return true;
        }
        if (templateCountries == null) {
            return false;
        }
        java.util.List<String> named = templateCountries.stream()
                .filter(country -> country != null && !country.isBlank())
                .toList();
        // A planner sees another planner's Template only if they cover every country it visits.
        return !named.isEmpty() && named.stream().allMatch(country -> coversCountry(user, country));
    }

    /** Ids of the Templates (other planners' included) whose every country this user covers. */
    public java.util.Set<Long> visibleTemplateIds(User user, String templateStatus) {
        java.util.Map<Long, java.util.Set<String>> countriesById = new java.util.HashMap<>();
        for (Object[] row : dateItemRepository.findItineraryCountriesByStatus(templateStatus)) {
            countriesById.computeIfAbsent((Long) row[0], id -> new java.util.HashSet<>()).add((String) row[1]);
        }
        java.util.Set<Long> visible = new java.util.HashSet<>();
        countriesById.forEach((id, countries) -> {
            if (canSeeTemplate(user, countries)) {
                visible.add(id);
            }
        });
        return visible;
    }

    /** Whether this user may see (and so copy) a Template that belongs to someone else. */
    public boolean canSeeTemplate(User user, Long itineraryId) {
        return canSeeTemplate(user, dateItemRepository.findCountriesByItineraryId(itineraryId));
    }

    /** Whether the actor may give an account this role. */
    public static boolean canAssignRole(User actor, String role) {
        String actorRole = roleOf(actor);
        if (!Roles.isValid(role)) {
            return false;
        }
        return Roles.DEVELOPER.equals(actorRole) || Roles.rank(role) < Roles.rank(actorRole);
    }

    /** Whether the actor may change this account (password, role, active). */
    public static boolean canManageAccount(User actor, User target) {
        String actorRole = roleOf(actor);
        if (Roles.DEVELOPER.equals(actorRole)) {
            return true;
        }
        return Roles.atLeast(actorRole, Roles.MANAGER) && Roles.rank(roleOf(target)) < Roles.rank(actorRole);
    }

    public void requireCanManageAccount(User target) {
        if (!canManageAccount(currentUser(), target)) {
            throw forbidden("You can't change an account at or above your own role");
        }
    }

    public void requireCanAssignRole(String role) {
        if (!Roles.isValid(role)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Role must be one of " + String.join(", ", Roles.ALL));
        }
        if (!canAssignRole(currentUser(), role)) {
            throw forbidden("You can't give a role at or above your own");
        }
    }

    public static ResponseStatusException forbidden(String reason) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, reason);
    }
}
