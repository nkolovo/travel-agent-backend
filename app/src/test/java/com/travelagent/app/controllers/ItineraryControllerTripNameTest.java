package com.travelagent.app.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.travelagent.app.dto.ItineraryDto;

import org.junit.jupiter.api.Test;

class ItineraryControllerTripNameTest {

    private static String nameOf(String name) {
        ItineraryDto dto = new ItineraryDto();
        dto.setName(name);
        return ItineraryController.tripName(dto);
    }

    @Test
    void unnamedItinerariesGetANeutralNameInsteadOfNull() {
        assertEquals("Your itinerary", nameOf(null));
        assertEquals("Your itinerary", nameOf("  "));
        assertEquals("Your itinerary", nameOf("Insert Title Here"));
    }

    @Test
    void realNamesAreKept() {
        assertEquals("The Cyclades, slowly", nameOf(" The Cyclades, slowly "));
    }
}
