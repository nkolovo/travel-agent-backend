package com.travelagent.app.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.travelagent.app.models.Item;

import org.junit.jupiter.api.Test;

import java.util.List;

class SharingBackfillTest {

    @Test
    void supplierTakesTheMostCommonCountryOfItsItems() {
        assertEquals("Croatia", SharingBackfill.mostCommonCountry(
                List.of(item("Croatia"), item("Italy"), item(" Croatia "), item(null))));
        assertNull(SharingBackfill.mostCommonCountry(List.of(item(null), item(" "))));
    }

    private static Item item(String country) {
        Item item = new Item();
        item.setCountry(country);
        return item;
    }
}
