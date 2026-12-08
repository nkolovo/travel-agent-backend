package com.travelagent.app.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.travelagent.app.dto.ItineraryDto;
import com.travelagent.app.models.Client;
import com.travelagent.app.models.Date;
import com.travelagent.app.models.DateItem;
import com.travelagent.app.models.Item;
import com.travelagent.app.models.Itinerary;
import com.travelagent.app.models.Traveler;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.DateRepository;
import com.travelagent.app.repositories.ItineraryRepository;
import com.travelagent.app.repositories.TravelerRepository;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

class ItineraryCopyTest {

    @Test
    void copyDuplicatesDaysItemsAndTravelersAsANewActiveItinerary() {
        ItineraryRepository itineraryRepository = mock(ItineraryRepository.class);
        DateRepository dateRepository = mock(DateRepository.class);
        ItineraryService service = new ItineraryService(mock(UserService.class), mock(ClientService.class),
                itineraryRepository, dateRepository, mock(DateItemRepository.class),
                mock(TravelerRepository.class));

        Client client = new Client("Smith/John");
        User original = new User();
        original.setUsername("original");
        User copier = new User();
        copier.setUsername("copier");

        Itinerary source = new Itinerary();
        source.setId(7L);
        source.setName("Greece honeymoon");
        source.setAgent("original");
        source.setUser(original);
        source.setClient(client);
        source.setReservationNumber("PG000041");
        source.setLeadName("Smith/John");
        source.setNumTravelers(2);
        source.setArrivalDate(LocalDate.of(2027, 6, 1));
        source.setDepartureDate(LocalDate.of(2027, 6, 2));
        source.setTripPrice(5000);
        source.setNetPrice(4000);
        source.setStatus("Sold");
        source.setDateSold(LocalDate.of(2026, 11, 1));
        source.setDocsSent(true);
        source.setShareableToken("secret");
        source.setImageName("cover.jpg");
        source.setNotes("notes");
        source.setCoverNote("See you in Porto!");

        Date day = new Date();
        day.setId(100L);
        day.setName("Arrive in Athens");
        day.setLocation("Athens");
        day.setDate("2027-06-01");
        day.setPlannerNote("Welcome!");
        day.setItinerary(source);
        Item catalogItem = new Item();
        DateItem hotel = new DateItem();
        hotel.setId(200L);
        hotel.setDate(day);
        hotel.setItem(catalogItem);
        hotel.setName("Hotel Grande Bretagne (customized)");
        hotel.setDescription("<b>Suite</b>");
        hotel.setRetailPrice(5000);
        hotel.setNetPrice(4000);
        hotel.setPdfName("voucher.pdf");
        hotel.setImageNames(Set.of("a.jpg", "b.jpg"));
        hotel.setPriority((short) 3);
        day.getDateItems().add(hotel);
        source.setDates(new ArrayList<>(List.of(day)));

        Traveler lead = new Traveler();
        lead.setId(300L);
        lead.setFirstName("John");
        lead.setLastName("Smith");
        lead.setPassportNumber("X123");
        lead.setLead(true);
        lead.setClient(client);
        lead.setItinerary(source);
        source.setTravelers(new ArrayList<>(List.of(lead)));

        when(itineraryRepository.findById(7L)).thenReturn(Optional.of(source));
        when(itineraryRepository.findNewestReservationNumber()).thenReturn("PG000041");
        AtomicReference<Itinerary> saved = new AtomicReference<>();
        when(itineraryRepository.save(any(Itinerary.class))).thenAnswer(inv -> {
            Itinerary it = inv.getArgument(0);
            it.setId(8L);
            saved.set(it);
            return it;
        });
        when(itineraryRepository.findByIdDto(anyLong())).thenReturn(Optional.of(new ItineraryDto()));
        when(dateRepository.findAllByItineraryId(anyLong())).thenReturn(List.of());

        service.copyItinerary(7L, copier);

        Itinerary copy = saved.get();
        assertNotSame(source, copy);
        assertEquals("Greece honeymoon (copy)", copy.getName());
        assertEquals("PG000042", copy.getReservationNumber());
        assertEquals("copier", copy.getAgent());
        assertSame(copier, copy.getUser());
        assertEquals(LocalDate.now(), copy.getCreatedDate());
        assertEquals("Active", copy.getStatus());
        assertNull(copy.getDateSold());
        assertFalse(copy.isDocsSent());
        assertNull(copy.getShareableToken());
        assertSame(client, copy.getClient());
        assertEquals("Smith/John", copy.getLeadName());
        assertEquals(2, copy.getNumTravelers());
        assertEquals(LocalDate.of(2027, 6, 1), copy.getArrivalDate());
        assertEquals(LocalDate.of(2027, 6, 2), copy.getDepartureDate());
        assertEquals(5000, copy.getTripPrice());
        assertEquals(4000, copy.getNetPrice());
        assertEquals("cover.jpg", copy.getImageName());
        assertEquals("notes", copy.getNotes());
        assertEquals("See you in Porto!", copy.getCoverNote());

        assertEquals(1, copy.getDates().size());
        Date copiedDay = copy.getDates().get(0);
        assertNotSame(day, copiedDay);
        assertNull(copiedDay.getId());
        assertSame(copy, copiedDay.getItinerary());
        assertEquals("Arrive in Athens", copiedDay.getName());
        assertEquals("Athens", copiedDay.getLocation());
        assertEquals("2027-06-01", copiedDay.getDate());
        assertEquals("Welcome!", copiedDay.getPlannerNote());

        assertEquals(1, copiedDay.getDateItems().size());
        DateItem copiedHotel = copiedDay.getDateItems().iterator().next();
        assertNotSame(hotel, copiedHotel);
        assertNull(copiedHotel.getId());
        assertSame(copiedDay, copiedHotel.getDate());
        assertSame(catalogItem, copiedHotel.getItem());
        assertEquals("Hotel Grande Bretagne (customized)", copiedHotel.getName());
        assertEquals("<b>Suite</b>", copiedHotel.getDescription());
        assertEquals(5000, copiedHotel.getRetailPrice());
        assertEquals(4000, copiedHotel.getNetPrice());
        assertEquals("voucher.pdf", copiedHotel.getPdfName());
        assertEquals(Set.of("a.jpg", "b.jpg"), copiedHotel.getImageNames());
        assertNotSame(hotel.getImageNames(), copiedHotel.getImageNames());
        assertEquals((short) 3, copiedHotel.getPriority());

        assertEquals(1, copy.getTravelers().size());
        Traveler copiedLead = copy.getTravelers().get(0);
        assertNotSame(lead, copiedLead);
        assertNull(copiedLead.getId());
        assertSame(copy, copiedLead.getItinerary());
        assertTrue(copiedLead.isLead());
        assertSame(client, copiedLead.getClient());
        assertEquals("X123", copiedLead.getPassportNumber());

        // The original is untouched
        assertEquals("Greece honeymoon", source.getName());
        assertSame(source, day.getItinerary());
        assertSame(day, hotel.getDate());
    }
}
