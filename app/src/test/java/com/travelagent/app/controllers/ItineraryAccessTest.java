package com.travelagent.app.controllers;

import static com.travelagent.app.controllers.AuthControllerSecurityTest.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelagent.app.dto.ItineraryDto;
import com.travelagent.app.models.Itinerary;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.DateRepository;
import com.travelagent.app.repositories.ItineraryRepository;
import com.travelagent.app.repositories.UserRepository;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.JwtUtil;
import com.travelagent.app.security.SecurityConfig;
import com.travelagent.app.security.TokenRevocation;
import com.travelagent.app.services.DateItemService;
import com.travelagent.app.services.GcsImageService;
import com.travelagent.app.services.GcsPdfService;
import com.travelagent.app.services.ItineraryGlanceService;
import com.travelagent.app.services.ItineraryService;
import com.travelagent.app.services.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Optional;

/** Planners only reach their own itineraries (plus Templates whose every country they cover, to copy). */
@WebMvcTest(ItineraryController.class)
@Import({ SecurityConfig.class, AccessGuard.class })
class ItineraryAccessTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TokenRevocation tokenRevocation;
    @MockitoBean
    private JwtUtil jwtUtil;
    @MockitoBean
    private UserRepository userRepository;
    @MockitoBean
    private ItineraryRepository itineraryRepository;
    @MockitoBean
    private DateRepository dateRepository;
    @MockitoBean
    private DateItemRepository dateItemRepository;
    @MockitoBean
    private ItineraryService itineraryService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private DateItemService dateItemService;
    @MockitoBean
    private GcsImageService gcsImageService;
    @MockitoBean
    private GcsPdfService gcsPdfService;
    @MockitoBean
    private ItineraryGlanceService itineraryGlanceService;

    private final User anna = user("anna", "PLANNER");
    private final User ben = user("ben", "PLANNER");

    @BeforeEach
    void setUp() {
        anna.setId(1L);
        ben.setId(2L);
        signIn(anna);
        signIn(ben);
        signIn(user("chris", "MANAGER"));
        signIn(user("dev", "DEVELOPER"));

        Itinerary annas = new Itinerary();
        annas.setId(10L);
        annas.setAgent("anna");
        annas.setUser(anna);
        when(itineraryRepository.findById(10L)).thenReturn(Optional.of(annas));
        when(itineraryService.getItineraryById(10L)).thenReturn(dto(10L, "anna"));
        when(itineraryService.getAllItineraries())
                .thenReturn(List.of(dto(10L, "anna"), dto(11L, "ben"), dto(12L, "ANNA")));
        when(userService.getUserByUsername("ben")).thenReturn(ben);
    }

    @Test
    void plannersOnlyListTheirOwnItineraries() throws Exception {
        mvc.perform(as(get("/api/itineraries"), "anna"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(10))
                .andExpect(jsonPath("$[1].id").value(12));
        mvc.perform(as(get("/api/itineraries"), "chris"))
                .andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void plannersCannotOpenAnotherPlannersItinerary() throws Exception {
        mvc.perform(as(get("/api/itineraries/10"), "anna")).andExpect(status().isOk());
        mvc.perform(as(get("/api/itineraries/10"), "ben")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/itineraries/10"), "chris")).andExpect(status().isOk());
        mvc.perform(as(json(patch("/api/itineraries/10/status"), "{\"status\":\"Sold\"}"), "ben"))
                .andExpect(status().isForbidden());
        verify(itineraryService, never()).updateStatus(any(), any());
    }

    @Test
    void plannersSeeAndCopyTemplatesOnlyWhenTheyCoverEveryCountry() throws Exception {
        ben.setCountries(new java.util.HashSet<>(List.of("Croatia")));
        ItineraryDto croatia = dto(20L, "chris");
        croatia.setStatus("Template");
        ItineraryDto italy = dto(21L, "chris");
        italy.setStatus("Template");
        ItineraryDto croatiaSlovenia = dto(22L, "chris");
        croatiaSlovenia.setStatus("Template");
        ItineraryDto untagged = dto(23L, "chris");
        untagged.setStatus("Template");
        when(itineraryService.getAllItineraries())
                .thenReturn(List.of(dto(10L, "anna"), croatia, italy, croatiaSlovenia, untagged));
        when(dateItemRepository.findItineraryCountriesByStatus("Template")).thenReturn(List.of(
                new Object[] { 20L, "Croatia" }, new Object[] { 21L, "Italy" },
                new Object[] { 22L, "Croatia" }, new Object[] { 22L, "Slovenia" }));
        mvc.perform(as(get("/api/itineraries"), "ben"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(20));
        mvc.perform(as(get("/api/itineraries"), "chris"))
                .andExpect(jsonPath("$.length()").value(5));

        when(itineraryService.getEntityById(20L)).thenReturn(template(20L));
        when(itineraryService.getEntityById(21L)).thenReturn(template(21L));
        when(dateItemRepository.findCountriesByItineraryId(20L)).thenReturn(List.of("Croatia"));
        when(dateItemRepository.findCountriesByItineraryId(21L)).thenReturn(List.of("Italy"));
        when(itineraryRepository.findById(21L)).thenReturn(Optional.of(template(21L)));
        Itinerary annas = itineraryRepository.findById(10L).get();
        when(itineraryService.getEntityById(10L)).thenReturn(annas);

        mvc.perform(as(post("/api/itineraries/20/copy"), "ben")).andExpect(status().isCreated());
        mvc.perform(as(post("/api/itineraries/21/copy"), "ben")).andExpect(status().isForbidden());
        when(itineraryService.getEntityById(22L)).thenReturn(template(22L));
        when(itineraryRepository.findById(22L)).thenReturn(Optional.of(template(22L)));
        when(dateItemRepository.findCountriesByItineraryId(22L)).thenReturn(List.of("Croatia", "Slovenia"));
        mvc.perform(as(post("/api/itineraries/22/copy"), "ben")).andExpect(status().isForbidden());
        when(itineraryService.getEntityById(23L)).thenReturn(template(23L));
        when(itineraryRepository.findById(23L)).thenReturn(Optional.of(template(23L)));
        when(dateItemRepository.findCountriesByItineraryId(23L)).thenReturn(List.of());
        mvc.perform(as(post("/api/itineraries/23/copy"), "ben")).andExpect(status().isForbidden());
        mvc.perform(as(post("/api/itineraries/10/copy"), "ben")).andExpect(status().isForbidden());
        // Seeing a Template doesn't let another planner open or change it
        when(itineraryRepository.findById(20L)).thenReturn(Optional.of(template(20L)));
        mvc.perform(as(get("/api/itineraries/20"), "ben")).andExpect(status().isForbidden());
    }

    @Test
    void plannersDeleteOnlyTheirOwnItineraries() throws Exception {
        mvc.perform(as(delete("/api/itineraries/delete/10"), "ben")).andExpect(status().isForbidden());
        verify(itineraryService, never()).deleteItinerary(any());

        mvc.perform(as(delete("/api/itineraries/delete/10"), "anna")).andExpect(status().isOk());
        mvc.perform(as(delete("/api/itineraries/delete/10"), "chris")).andExpect(status().isOk());
        mvc.perform(as(delete("/api/itineraries/delete/10"), "dev")).andExpect(status().isOk());
    }

    private static Itinerary template(Long id) {
        Itinerary template = new Itinerary();
        template.setId(id);
        template.setAgent("chris");
        template.setStatus("Template");
        return template;
    }

    @Test
    void onlyManagersReassignItineraries() throws Exception {
        String body = "{\"username\":\"ben\"}";
        mvc.perform(as(json(patch("/api/itineraries/10/planner"), body), "anna")).andExpect(status().isForbidden());
        verify(itineraryService, never()).reassignPlanner(any(), any());

        mvc.perform(as(json(patch("/api/itineraries/10/planner"), body), "chris")).andExpect(status().isOk());
        verify(itineraryService).reassignPlanner(eq(10L), eq(ben));
    }

    private void signIn(User user) {
        when(jwtUtil.extractUsername(user.getUsername() + "-token")).thenReturn(user.getUsername());
        when(userRepository.findByUsername(user.getUsername())).thenReturn(Optional.of(user));
    }

    private static ItineraryDto dto(Long id, String agent) {
        ItineraryDto dto = new ItineraryDto();
        dto.setId(id);
        dto.setAgent(agent);
        return dto;
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String username) {
        return request.header("Authorization", "Bearer " + username + "-token");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
