package com.travelagent.app.services;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class ItineraryServiceTravelRangeTest {

    @Test
    void rangeFollowsDaysMovedLater() {
        // A trip moved from June to July must not keep June as its arrival
        LocalDate[] range = ItineraryService.travelRange(List.of("2027-07-03", "2027-07-01", "2027-07-02"));
        assertArrayEquals(new LocalDate[] { LocalDate.of(2027, 7, 1), LocalDate.of(2027, 7, 3) }, range);
    }

    @Test
    void skipsMissingOrBadDates() {
        LocalDate[] range = ItineraryService.travelRange(Arrays.asList(null, "", "oops", "2027-05-10"));
        assertArrayEquals(new LocalDate[] { LocalDate.of(2027, 5, 10), LocalDate.of(2027, 5, 10) }, range);
    }

    @Test
    void noDaysMeansNoRange() {
        assertNull(ItineraryService.travelRange(List.of()));
    }
}
