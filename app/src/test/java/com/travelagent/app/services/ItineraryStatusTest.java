package com.travelagent.app.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.app.models.Itinerary;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.DateRepository;
import com.travelagent.app.repositories.ItineraryRepository;
import com.travelagent.app.repositories.TravelerRepository;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

class ItineraryStatusTest {

    private final ItineraryRepository itineraryRepository = mock(ItineraryRepository.class);
    private final ItineraryService service = new ItineraryService(mock(UserService.class),
            mock(ClientService.class), itineraryRepository, mock(DateRepository.class),
            mock(DateItemRepository.class), mock(TravelerRepository.class));

    @Test
    void statusListHasActiveAsDefaultAndNoProposal() {
        assertEquals("Active", ItineraryService.DEFAULT_STATUS);
        assertEquals(List.of("Active", "Sold", "Completed", "Cancelled", "Archived", "Template"),
                ItineraryService.ALLOWED_STATUSES);
    }

    @Test
    void oldNamesAndMissingStatusesNormalizeToTheNewList() {
        assertEquals("Active", ItineraryService.normalizeStatus(null));
        assertEquals("Active", ItineraryService.normalizeStatus(" "));
        assertEquals("Active", ItineraryService.normalizeStatus("Proposal"));
        assertEquals("Cancelled", ItineraryService.normalizeStatus("Canceled"));
        assertEquals("Sold", ItineraryService.normalizeStatus("Sold"));
    }

    @Test
    void updateStatusSavesOldNamesAsTheirNewNames() {
        Itinerary itinerary = new Itinerary();
        when(itineraryRepository.findById(7L)).thenReturn(Optional.of(itinerary));

        assertTrue(service.updateStatus(7L, "Canceled"));
        assertEquals("Cancelled", itinerary.getStatus());

        assertTrue(service.updateStatus(7L, "Proposal"));
        assertEquals("Active", itinerary.getStatus());
    }

    @Test
    void updateStatusRejectsUnknownOrBlankStatuses() {
        assertFalse(service.updateStatus(7L, "Booked"));
        assertFalse(service.updateStatus(7L, ""));
        assertFalse(service.updateStatus(7L, null));
        verify(itineraryRepository, never()).save(any());
    }

    @Test
    void migrationRenamesOldStatusesAndFillsMissingOnes() {
        new StatusMigration(itineraryRepository).run(null);

        verify(itineraryRepository).renameStatus("Proposal", "Active");
        verify(itineraryRepository).renameStatus("Canceled", "Cancelled");
        verify(itineraryRepository).fillMissingStatus("Active");
    }
}
