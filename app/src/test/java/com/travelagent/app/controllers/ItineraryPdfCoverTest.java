package com.travelagent.app.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.travelagent.app.dto.DateDto;
import com.travelagent.app.dto.DateItemDto;
import com.travelagent.app.dto.ItineraryDto;
import com.travelagent.app.models.Traveler;
import com.travelagent.app.models.User;
import com.travelagent.app.services.ItineraryGlanceService;
import com.travelagent.app.services.ItineraryGlanceService.Stop;

import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;

/**
 * Cover page of the full itinerary PDF. The render test writes target/cover-preview.pdf so the
 * layout can be eyeballed; set COVER_IMAGE to a local JPEG/PNG path to preview it with a photo.
 */
class ItineraryPdfCoverTest {

    @Test
    void tripDatesCollapseSharedMonthAndYear() {
        assertEquals("September 15 – 24, 2027",
                ItineraryController.tripDates(LocalDate.parse("2027-09-15"), LocalDate.parse("2027-09-24")));
        assertEquals("September 28 – October 5, 2026",
                ItineraryController.tripDates(LocalDate.parse("2026-09-28"), LocalDate.parse("2026-10-05")));
        assertEquals("December 28, 2026 – January 4, 2027",
                ItineraryController.tripDates(LocalDate.parse("2026-12-28"), LocalDate.parse("2027-01-04")));
        assertEquals("May 1, 2027", ItineraryController.tripDates(LocalDate.parse("2027-05-01"), null));
        assertNull(ItineraryController.tripDates(null, null));
    }

    @Test
    void travelerLineListsLeadFirstAndSkipsUnnamed() {
        Traveler anna = traveler("Anna", "Pianta", false);
        Traveler thomas = traveler("Thomas", "Pianta", true);
        Traveler blank = traveler(null, " ", false);
        assertEquals("Thomas Pianta (lead), Anna Pianta",
                ItineraryController.travelerLine(List.of(anna, blank, thomas)));
        assertNull(ItineraryController.travelerLine(List.of(blank)));
        assertNull(ItineraryController.travelerLine(null));
    }

    @Test
    void rendersCoverWithBrandWordmarkAndNoLogoImage() throws Exception {
        ItineraryDto itinerary = new ItineraryDto();
        itinerary.setName("Thomas Pianta Portugal 2027");
        itinerary.setReservationNumber("PG000046");
        itinerary.setLeadName("Pianta / Thomas");
        itinerary.setNumTravelers(3);
        itinerary.setArrivalDate(LocalDate.parse("2027-09-15"));
        itinerary.setDepartureDate(LocalDate.parse("2027-09-24"));
        DateDto arrivalDay = new DateDto();
        arrivalDay.setId(1L);
        arrivalDay.setDate("2027-09-15");
        arrivalDay.setName("Arrival in Porto");
        itinerary.setDates(List.of(arrivalDay));
        DateItemDto transfer = new DateItemDto();
        transfer.setDate(arrivalDay);
        transfer.setPriority((short) 1);
        transfer.setName("Arrival Transfer Porto Airport to Hotel - Private");
        transfer.setDescription("Arriving on: UA 144 at 09:45<br/>Your driver will be waiting after you collect your luggage.");
        String coverImage = System.getenv("COVER_IMAGE");
        if (coverImage != null && Files.exists(Path.of(coverImage))) {
            String type = coverImage.toLowerCase().endsWith(".png") ? "png" : "jpeg";
            itinerary.setCoverImageUrl("data:image/" + type + ";base64,"
                    + Base64.getEncoder().encodeToString(Files.readAllBytes(Path.of(coverImage))));
        }

        User planner = new User();
        planner.setFullName("Nikolas Kolovos");
        planner.setEmail("planner@example.com");
        planner.setPhoneNumber("+1 555 000 0000");
        List<Traveler> travelers = List.of(traveler("Thomas", "Pianta", true));

        Context context = new Context();
        context.setVariable("itinerary", itinerary);
        context.setVariable("travelers", travelers);
        context.setVariable("dateItems", List.of(transfer));
        context.setVariable("user", planner);
        context.setVariable("edgeFadeUrl", "data:image/png;base64," + Base64.getEncoder().encodeToString(
                getClass().getClassLoader().getResourceAsStream("static/img/edge-fade.png").readAllBytes()));
        ItineraryController.addCoverVariables(context, itinerary, travelers,
                List.of(new Stop("Porto", 3L), new Stop("Lisbon", 3L), new Stop("Albufeira", 3L)));
        ItineraryController.addPlannerVariables(context, planner);

        String html = templateEngine().process("itinerary-pdf", context);
        assertTrue(html.contains("Travel <em>Personally</em>"));
        assertFalse(html.contains("logo-tag"));
        assertTrue(html.contains("September 15 – 24, 2027"));
        assertTrue(html.contains("10 days"));
        assertTrue(html.contains("3 nights"));
        assertTrue(html.contains("— Nikolas"));
        assertTrue(html.contains("Every detail planned just for you."));

        itinerary.setCoverNote("Can't wait for you to see Porto, Thomas!");
        html = templateEngine().process("itinerary-pdf", context);
        assertTrue(html.contains("see Porto, Thomas!"));
        assertFalse(html.contains("Every detail planned just for you."));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfRendererBuilder builder = new PdfRendererBuilder();
        builder.withHtmlContent(html.replace("&nbsp;", "&#160;").replace("<!doctype html>", "<!DOCTYPE html>").trim(),
                null);
        ItineraryGlanceService.registerBrandFonts(builder);
        builder.toStream(out);
        builder.useFastMode();
        builder.run();
        Path target = Path.of("target", "cover-preview.pdf");
        Files.createDirectories(target.getParent());
        Files.write(target, out.toByteArray());
        assertTrue(out.size() > 1000);
    }

    private static Traveler traveler(String first, String last, boolean lead) {
        Traveler t = new Traveler();
        t.setFirstName(first);
        t.setLastName(last);
        t.setLead(lead);
        return t;
    }

    private static SpringTemplateEngine templateEngine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }
}
