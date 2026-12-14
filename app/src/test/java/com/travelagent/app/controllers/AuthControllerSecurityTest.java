package com.travelagent.app.controllers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelagent.app.models.Role;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.DateRepository;
import com.travelagent.app.repositories.ItineraryRepository;
import com.travelagent.app.repositories.UserRepository;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.JwtUtil;
import com.travelagent.app.security.SecurityConfig;
import com.travelagent.app.security.TokenRevocation;
import com.travelagent.app.services.RoleService;
import com.travelagent.app.services.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Optional;

/**
 * Account management under /api/auth: login and logout are public; Managers manage Planner
 * accounts only; Developers manage every account and are the only ones who delete.
 */
@WebMvcTest(AuthController.class)
@Import({ SecurityConfig.class, AccessGuard.class })
class AuthControllerSecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TokenRevocation tokenRevocation;
    @MockitoBean
    private JwtUtil jwtUtil;
    @MockitoBean
    private UserRepository userRepository;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private RoleService roleService;
    @MockitoBean
    private ItineraryRepository itineraryRepository;
    @MockitoBean
    private DateRepository dateRepository;
    @MockitoBean
    private DateItemRepository dateItemRepository;

    private static final String UPDATE = "{\"username\":\"victim\"}";
    private final User victim = user("victim", "PLANNER");
    private final User otherManager = user("othermanager", "MANAGER");

    @BeforeEach
    void setUp() {
        victim.setPassword(BCrypt.hashpw("old-password", BCrypt.gensalt(4)));
        signIn("dev", "DEVELOPER");
        signIn("manager", "MANAGER");
        signIn("planner", "PLANNER");
        when(userService.getUserByUsername("victim")).thenReturn(victim);
        when(userService.getUserByUsername("othermanager")).thenReturn(otherManager);
        when(userService.findByUsername(any())).thenReturn(Optional.empty());
        when(roleService.findByName(any())).thenAnswer(inv -> role(inv.getArgument(0)));
    }

    @Test
    void anonymousCannotRegisterUpdateOrDeleteAccounts() throws Exception {
        mvc.perform(json(post("/api/auth/register"), "{\"username\":\"intruder\",\"password\":\"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(json(post("/api/auth/update"), UPDATE)).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/auth/delete"), "victim")).andExpect(status().isForbidden());

        verify(userService, never()).saveUser(any());
        verify(userService, never()).deleteUser(any());
    }

    @Test
    void plannersCannotManageAccounts() throws Exception {
        mvc.perform(as(json(post("/api/auth/register"), "{\"username\":\"x\",\"password\":\"x\"}"), "planner"))
                .andExpect(status().isForbidden());
        mvc.perform(as(json(post("/api/auth/update"), UPDATE), "planner")).andExpect(status().isForbidden());
        mvc.perform(as(json(post("/api/auth/delete"), "victim"), "planner")).andExpect(status().isForbidden());

        verify(userService, never()).saveUser(any());
        verify(userService, never()).deleteUser(any());
    }

    @Test
    void managerCanAddPlannersButNotManagersOrDevelopers() throws Exception {
        mvc.perform(as(json(post("/api/auth/register"), "{\"username\":\"new\"}"), "manager"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.temporaryPassword").isString());
        verify(userService).saveUser(argThat(u -> "new".equals(u.getUsername())
                && "PLANNER".equals(u.getRole().getName())
                && Boolean.TRUE.equals(u.getMustChangePassword())));

        for (String role : List.of("MANAGER", "DEVELOPER", "ADMIN")) {
            mvc.perform(as(json(post("/api/auth/register"),
                    "{\"username\":\"boss\",\"role\":\"" + role + "\"}"), "manager"))
                    .andExpect(status().isForbidden());
        }
        verify(userService, never()).saveUser(argThat(u -> "boss".equals(u.getUsername())));
    }

    @Test
    void developerCanAddAManager() throws Exception {
        mvc.perform(as(json(post("/api/auth/register"),
                "{\"username\":\"boss\",\"password\":\"pw\",\"role\":\"MANAGER\",\"fullName\":\"Boss\"}"), "dev"))
                .andExpect(status().isOk());
        verify(userService).saveUser(argThat(u -> "boss".equals(u.getUsername())
                && "MANAGER".equals(u.getRole().getName()) && "Boss".equals(u.getFullName())));
    }

    @Test
    void managerResetsAPlannerToATemporaryPasswordButNotAnotherManager() throws Exception {
        String body = mvc.perform(as(json(post("/api/auth/update"), UPDATE), "manager"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String temporary = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body)
                .get("temporaryPassword").asText();
        // Stored as a hash, and the user must replace it at next sign-in
        verify(userService).saveUser(argThat(u -> !temporary.equals(u.getPassword())
                && BCrypt.checkpw(temporary, u.getPassword())
                && Boolean.TRUE.equals(u.getMustChangePassword())));

        mvc.perform(as(json(post("/api/auth/update"), "{\"username\":\"othermanager\"}"), "manager"))
                .andExpect(status().isForbidden());
    }

    @Test
    void temporaryPasswordGivesNoSessionUntilTheUserChoosesTheirOwn() throws Exception {
        victim.setMustChangePassword(true);
        when(userService.findByUsername("victim")).thenReturn(Optional.of(victim));

        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"victim\",\"password\":\"old-password\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value("true"))
                .andExpect(jsonPath("$.token").doesNotExist());

        mvc.perform(json(post("/api/auth/change-password"),
                "{\"username\":\"victim\",\"currentPassword\":\"wrong\",\"newPassword\":\"brand-new-pw\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/auth/change-password"),
                "{\"username\":\"victim\",\"currentPassword\":\"old-password\",\"newPassword\":\"short\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/auth/change-password"),
                "{\"username\":\"victim\",\"currentPassword\":\"old-password\",\"newPassword\":\"brand-new-pw\"}"))
                .andExpect(status().isOk());
        verify(userService).saveUser(argThat(u -> BCrypt.checkpw("brand-new-pw", u.getPassword())
                && Boolean.FALSE.equals(u.getMustChangePassword())));
    }

    @Test
    void onlyDevelopersDeleteAccounts() throws Exception {
        mvc.perform(as(json(post("/api/auth/delete"), "victim"), "manager")).andExpect(status().isForbidden());
        verify(userService, never()).deleteUser(any());

        mvc.perform(as(json(post("/api/auth/delete"), "victim"), "dev")).andExpect(status().isOk());
        verify(userService).deleteUser("victim");
    }

    @Test
    void accountsWithItinerariesAreNotDeleted() throws Exception {
        victim.setItineraries(List.of(new com.travelagent.app.models.Itinerary()));
        mvc.perform(as(json(post("/api/auth/delete"), "victim"), "dev")).andExpect(status().isConflict());
        verify(userService, never()).deleteUser(any());
    }

    @Test
    void loginStaysPublicAndWorksWithoutContactDetails() throws Exception {
        when(userService.findByUsername("victim")).thenReturn(Optional.of(victim));
        when(jwtUtil.generateToken("victim", "PLANNER")).thenReturn("token");

        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"victim\",\"password\":\"old-password\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout")).andExpect(status().isOk());
    }

    @Test
    void logoutRevokesTheCallersToken() throws Exception {
        mvc.perform(as(post("/api/auth/logout"), "dev")).andExpect(status().isOk());
        verify(tokenRevocation).revoke("dev-token");
    }

    @Test
    void loggedOutTokensAreTreatedAsSignedOut() throws Exception {
        when(tokenRevocation.isRevoked("dev-token")).thenReturn(true);

        mvc.perform(as(json(post("/api/auth/delete"), "victim"), "dev")).andExpect(status().isForbidden());
        verify(userService, never()).deleteUser(any());
    }

    @Test
    void deactivatedAccountsCannotSignIn() throws Exception {
        victim.setActive(false);
        when(userService.findByUsername("victim")).thenReturn(Optional.of(victim));

        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"victim\",\"password\":\"old-password\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void wrongPasswordOrUnknownUserIsUnauthorized() throws Exception {
        when(userService.findByUsername("victim")).thenReturn(Optional.of(victim));
        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"victim\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"ghost\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized());
    }

    private void signIn(String username, String roleName) {
        when(jwtUtil.extractUsername(username + "-token")).thenReturn(username);
        when(userRepository.findByUsername(username)).thenReturn(Optional.of(user(username, roleName)));
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String username) {
        return request.header("Authorization", "Bearer " + username + "-token");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    static Role role(String name) {
        Role role = new Role();
        role.setName(name);
        return role;
    }

    static User user(String username, String roleName) {
        User user = new User();
        user.setUsername(username);
        user.setRole(role(roleName));
        return user;
    }
}
