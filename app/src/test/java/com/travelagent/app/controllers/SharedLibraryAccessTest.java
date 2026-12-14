package com.travelagent.app.controllers;

import static com.travelagent.app.controllers.AuthControllerSecurityTest.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelagent.app.dto.ItemDto;
import com.travelagent.app.dto.SupplierDto;
import com.travelagent.app.models.Item;
import com.travelagent.app.models.Supplier;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.DateRepository;
import com.travelagent.app.repositories.ItineraryRepository;
import com.travelagent.app.repositories.UserRepository;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.JwtUtil;
import com.travelagent.app.security.SecurityConfig;
import com.travelagent.app.security.TokenRevocation;
import com.travelagent.app.services.GcsImageService;
import com.travelagent.app.services.ItemService;
import com.travelagent.app.services.SupplierService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/** Items and suppliers are shared by country; only whoever added one (or a manager) changes it. */
@WebMvcTest({ ItemController.class, SupplierController.class })
@Import({ SecurityConfig.class, AccessGuard.class })
class SharedLibraryAccessTest {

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
    private ItemService itemService;
    @MockitoBean
    private SupplierService supplierService;
    @MockitoBean
    private GcsImageService gcsImageService;

    @BeforeEach
    void setUp() {
        User anna = user("anna", "PLANNER");
        anna.setCountries(new HashSet<>(List.of("Croatia", "Italy")));
        User ben = user("ben", "PLANNER");
        ben.setCountries(new HashSet<>(List.of("Croatia", "Switzerland")));
        signIn(anna);
        signIn(ben);
        signIn(user("chris", "MANAGER"));
        signIn(user("carl", "PLANNER")); // no countries assigned yet

        when(itemService.getAllItems()).thenReturn(List.of(
                item(1L, "Croatia", "ben"), item(2L, "Italy", "anna"), item(3L, "Switzerland", "ben"),
                item(4L, null, null)));
        Item bensHotel = new Item();
        bensHotel.setCreatedBy("ben");
        when(itemService.findAnyById(1L)).thenReturn(bensHotel);

        SupplierDto ferry = new SupplierDto();
        ferry.setCompany("Jadrolinija");
        ferry.setCountry("Croatia");
        ferry.setCreatedBy("ben");
        SupplierDto swiss = new SupplierDto();
        swiss.setCompany("SBB");
        swiss.setCountry("Switzerland");
        swiss.setCreatedBy("ben");
        when(supplierService.getAllSuppliers()).thenReturn(List.of(ferry, swiss));
        Supplier bensFerry = new Supplier();
        bensFerry.setCreatedBy("ben");
        when(supplierService.findAnyById(5L)).thenReturn(bensFerry);
    }

    @Test
    void plannersSeeItemsInTheirCountriesButOnlyEditTheirOwn() throws Exception {
        // Anna covers Croatia and Italy: she sees Ben's Croatian item, her Italian one and the
        // untagged one, but not Ben's Swiss item
        mvc.perform(as(get("/api/items"), "anna"))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].editable").value(false))
                .andExpect(jsonPath("$[1].id").value(2))
                .andExpect(jsonPath("$[1].editable").value(true))
                .andExpect(jsonPath("$[2].id").value(4));
        mvc.perform(as(get("/api/items"), "chris")).andExpect(jsonPath("$.length()").value(4));
        // Ben's own Swiss item stays visible to him because he covers Switzerland; Carl, with no
        // countries, only sees the untagged item
        mvc.perform(as(get("/api/items"), "ben")).andExpect(jsonPath("$.length()").value(3));
        mvc.perform(as(get("/api/items"), "carl"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(4));

        mvc.perform(as(post("/api/items/remove/1"), "anna")).andExpect(status().isForbidden());
        verify(itemService, never()).removeItem(any());
        mvc.perform(as(post("/api/items/remove/1"), "ben")).andExpect(status().isOk());
        mvc.perform(as(post("/api/items/remove/1"), "chris")).andExpect(status().isOk());
    }

    @Test
    void plannersOnlyPickTheirOwnCountriesAndLocations() throws Exception {
        when(itemService.getCountries()).thenReturn(List.of("Croatia", "Greece", "Italy"));
        com.travelagent.app.models.Country croatia = new com.travelagent.app.models.Country();
        croatia.setName("Croatia");
        com.travelagent.app.models.Country greece = new com.travelagent.app.models.Country();
        greece.setName("Greece");
        com.travelagent.app.models.Location split = new com.travelagent.app.models.Location();
        split.setName("Split");
        split.setCountry(croatia);
        com.travelagent.app.models.Location athens = new com.travelagent.app.models.Location();
        athens.setName("Athens");
        athens.setCountry(greece);
        when(itemService.getLocationEntities()).thenReturn(List.of(split, athens));

        mvc.perform(as(get("/api/items/countries"), "anna"))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0]").value("Croatia"))
                .andExpect(jsonPath("$[1]").value("Italy"));
        mvc.perform(as(get("/api/items/countries"), "chris")).andExpect(jsonPath("$.length()").value(3));
        // A planner with no countries assigned sees none, rather than all of them
        mvc.perform(as(get("/api/items/countries"), "carl")).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(as(get("/api/items/locations/by-country"), "carl")).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(as(get("/api/items/locations/by-country"), "anna"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("Split"))
                .andExpect(jsonPath("$[0].country").value("Croatia"));

        mvc.perform(as(post("/api/items/add/country/Spain"), "anna")).andExpect(status().isForbidden());
        mvc.perform(as(post("/api/items/add/location/Greece/Athens"), "anna")).andExpect(status().isForbidden());
        mvc.perform(as(post("/api/items/add/location/Croatia/Hvar"), "anna")).andExpect(status().isOk());
        mvc.perform(as(post("/api/items/save"), "anna").contentType("application/json")
                .content("{\"country\":\"Greece\",\"name\":\"x\"}")).andExpect(status().isForbidden());
        verify(itemService, never()).saveItem(any(), any());
    }

    @Test
    void plannersSeeSuppliersInTheirCountriesButOnlyRemoveTheirOwn() throws Exception {
        mvc.perform(as(get("/api/suppliers/all-companies"), "anna"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0]").value("Jadrolinija"));

        mvc.perform(as(post("/api/suppliers/remove/5"), "anna")).andExpect(status().isForbidden());
        verify(supplierService, never()).removeSupplier(any());
        mvc.perform(as(post("/api/suppliers/remove/5"), "ben")).andExpect(status().isOk());
    }

    private void signIn(User user) {
        when(jwtUtil.extractUsername(user.getUsername() + "-token")).thenReturn(user.getUsername());
        when(userRepository.findByUsername(user.getUsername())).thenReturn(Optional.of(user));
    }

    private static ItemDto item(Long id, String country, String createdBy) {
        ItemDto item = new ItemDto();
        item.setId(id);
        item.setCountry(country);
        item.setCreatedBy(createdBy);
        return item;
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String username) {
        return request.header("Authorization", "Bearer " + username + "-token");
    }
}
