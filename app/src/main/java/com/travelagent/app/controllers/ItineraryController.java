package com.travelagent.app.controllers;

import com.travelagent.app.models.User;
import com.travelagent.app.models.Date;
import com.travelagent.app.models.Traveler;
import com.travelagent.app.models.Itinerary;
import com.travelagent.app.security.AccessGuard;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

import com.travelagent.app.dto.DateDto;
import com.travelagent.app.dto.DateItemDto;
import com.travelagent.app.dto.ItineraryDto;
import com.travelagent.app.dto.TravelerDto;
import com.travelagent.app.services.GcsImageService;
import com.travelagent.app.services.GcsPdfService;
import com.travelagent.app.services.ItineraryGlanceService;
import com.travelagent.app.services.ItineraryService;
import com.travelagent.app.services.UserService;
import com.travelagent.app.services.DateItemService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.Context;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/itineraries")
public class ItineraryController {

    private final ItineraryService itineraryService;
    private final DateItemService dateItemService;
    private final UserService userService;
    private final AccessGuard accessGuard;

    @Autowired
    private GcsImageService gcsImageService;
    @Autowired
    private GcsPdfService gcsPdfService;
    @Autowired
    private SpringTemplateEngine templateEngine;
    @Autowired
    private ItineraryGlanceService itineraryGlanceService;

    public ItineraryController(ItineraryService itineraryService, UserService userService,
            DateItemService dateItemService, AccessGuard accessGuard) {
        this.accessGuard = accessGuard;
        this.itineraryService = itineraryService;
        this.userService = userService;
        this.dateItemService = dateItemService;
    }

    /** Managers and Developers get every itinerary; Planners their own plus Templates in their countries. */
    @GetMapping
    public List<ItineraryDto> getAllItineraries(@RequestParam(required = false) String reservationNumber,
            @RequestParam(required = false) String leadName) {
        List<ItineraryDto> itineraries = reservationNumber != null || leadName != null
                ? itineraryService.getItinerariesByFilters(reservationNumber, leadName)
                : itineraryService.getAllItineraries();
        User currentUser = accessGuard.currentUser();
        if (accessGuard.isManager()) {
            return itineraries;
        }
        // Templates are shared by country: a planner also sees (to copy) other planners'
        // Templates whose activities are in a country they cover
        java.util.Set<Long> sharedTemplates = accessGuard.visibleTemplateIds(currentUser,
                ItineraryService.TEMPLATE_STATUS);
        return itineraries.stream()
                .filter(itinerary -> AccessGuard.canSeeAgent(currentUser, itinerary.getAgent())
                        || (ItineraryService.TEMPLATE_STATUS.equals(itinerary.getStatus())
                                && sharedTemplates.contains(itinerary.getId())))
                .toList();
    }

    @GetMapping("/{id}")
    public ItineraryDto getItineraryById(@PathVariable Long id) {
        accessGuard.requireItinerary(id);
        ItineraryDto itineraryDto = itineraryService.getItineraryById(id);
        if (itineraryDto.getImageName() != null) {
            String signedUrl = gcsImageService.getSignedUrl(itineraryDto.getImageName());
            itineraryDto.setCoverImageUrl(signedUrl);
        }
        return itineraryDto;
    }

    @PostMapping("/create")
    public ResponseEntity<Map<String, Long>> createItinerary(@RequestBody ItineraryDto itineraryDto) {
        // Planners always create for themselves; Managers may create one for another planner
        User currentUser = accessGuard.currentUser();
        if (!accessGuard.isManager() || itineraryDto.getAgent() == null || itineraryDto.getAgent().isBlank()) {
            itineraryDto.setAgent(currentUser.getUsername());
        }
        Map<HttpStatus, Long> result = itineraryService.createItinerary(itineraryDto);

        HttpStatus status = result.keySet().iterator().next();
        Long id = result.get(status);

        return ResponseEntity.status(status).body(Map.of("id", id));
    }

    @PatchMapping("/update")
    public ResponseEntity<String> updateItinerary(@RequestBody Map<String, Object> updates) {
        if (!(updates.get("itineraryId") instanceof Number itineraryId)) {
            return ResponseEntity.badRequest().body("itineraryId is required");
        }
        accessGuard.requireItinerary(itineraryId.longValue());
        itineraryService.updateItinerary(updates);
        return ResponseEntity.ok("Itinerary updated successfully.");
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<String> updateStatus(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        accessGuard.requireItinerary(id);
        Object status = body.get("status");
        if (!(status instanceof String) || !itineraryService.updateStatus(id, (String) status)) {
            return ResponseEntity.badRequest()
                    .body("Status must be one of " + String.join(", ", ItineraryService.ALLOWED_STATUSES));
        }
        return ResponseEntity.ok("Status updated.");
    }

    @PatchMapping("/{id}/cover-note")
    public ResponseEntity<String> updateCoverNote(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        accessGuard.requireItinerary(id);
        Object coverNote = body.get("coverNote");
        if (coverNote != null && !(coverNote instanceof String)) {
            return ResponseEntity.badRequest().body("coverNote must be text");
        }
        if (coverNote != null && ((String) coverNote).trim().length() > ItineraryService.COVER_NOTE_MAX_LENGTH) {
            return ResponseEntity.badRequest()
                    .body("Cover note must be " + ItineraryService.COVER_NOTE_MAX_LENGTH + " characters or fewer");
        }
        itineraryService.updateCoverNote(id, (String) coverNote);
        return ResponseEntity.ok("Cover note updated.");
    }

    @PatchMapping("/{id}/docs-sent")
    public ResponseEntity<String> updateDocsSent(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        accessGuard.requireItinerary(id);
        Object docsSent = body.get("docsSent");
        if (!(docsSent instanceof Boolean)) {
            return ResponseEntity.badRequest().body("docsSent must be true or false");
        }
        itineraryService.updateDocsSent(id, (Boolean) docsSent);
        return ResponseEntity.ok("Travel docs sent updated.");
    }

    /** Planners can delete their own itineraries; Managers and Developers any. */
    @DeleteMapping("/delete/{id}")
    public void deleteItinerary(@PathVariable Long id) {
        accessGuard.requireItinerary(id);
        itineraryService.deleteItinerary(id);
    }

    /**
     * Reassigns an itinerary to another planner (Managers and Developers only).
     * Body: {"username": "..."}. The new planner's details then appear on its PDFs.
     */
    @PatchMapping("/{id}/planner")
    public ResponseEntity<String> reassignPlanner(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        accessGuard.requireManager();
        if (!(body.get("username") instanceof String username) || username.isBlank()) {
            return ResponseEntity.badRequest().body("username is required");
        }
        User planner = userService.getUserByUsername(username.trim());
        if (!planner.isEnabled()) {
            return ResponseEntity.badRequest().body("That account is deactivated");
        }
        itineraryService.reassignPlanner(id, planner);
        return ResponseEntity.ok("Itinerary reassigned.");
    }

    @GetMapping("latest-reservation")
    public String getLatestReservation() {
        return itineraryService.getNextReservationNumber();
    }

    /** Duplicates an itinerary (days, items, travelers, notes) and returns the new copy. */
    @PostMapping("/{id}/copy")
    public ResponseEntity<ItineraryDto> copyItinerary(@PathVariable Long id,
            @AuthenticationPrincipal User currentUser) {
        // A planner may copy a Template in a country they cover; anything else only if it's theirs
        Itinerary source = itineraryService.getEntityById(id);
        boolean sharedTemplate = ItineraryService.TEMPLATE_STATUS.equals(source.getStatus())
                && accessGuard.canSeeTemplate(accessGuard.currentUser(), id);
        if (!sharedTemplate) {
            accessGuard.requireItinerary(id);
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(itineraryService.copyItinerary(id, currentUser));
        } catch (RuntimeException e) {
            System.err.println("Failed to copy itinerary " + id + ": " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @PostMapping("/{id}/upload-image")
    public ResponseEntity<String> uploadImage(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        accessGuard.requireItinerary(id);
        HttpStatus status = itineraryService.uploadItineraryImage(id, file);
        if (status == HttpStatus.OK) {
            return ResponseEntity.ok("Image uploaded successfully!");
        } else if (status == HttpStatus.UNSUPPORTED_MEDIA_TYPE) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid file type! Only images allowed.");
        } else {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Error uploading image");
        }
    }

    @PostMapping("/add/date/{itineraryId}")
    public Date AddDateToItinerary(@PathVariable Long itineraryId, @RequestBody DateDto date) {
        accessGuard.requireItinerary(itineraryId);
        return itineraryService.addDateToItinerary(itineraryId, date);
    }

    @PatchMapping("/update/date")
    public DateDto UpdateDateForItinerary(@RequestBody DateDto date) {
        accessGuard.requireDate(date.getId());
        return itineraryService.updateDateForItinerary(date);
    }

    @PostMapping("/remove/date/{dateId}/{itineraryId}")
    public boolean RemoveDateFromItinerary(@PathVariable Long dateId, @PathVariable Long itineraryId) {
        requireDateInItinerary(dateId, itineraryId);
        return itineraryService.removeDateFromItinerary(dateId, itineraryId);
    }

    @PostMapping("/{itineraryId}/notes/save")
    public boolean saveNotesToItinerary(@PathVariable Long itineraryId, @RequestBody String notes) {
        accessGuard.requireItinerary(itineraryId);
        return itineraryService.saveNotesToItinerary(itineraryId, notes);
    }

    @GetMapping("/{itineraryId}/travelers")
    public List<Traveler> getTravelers(@PathVariable Long itineraryId) {
        accessGuard.requireItinerary(itineraryId);
        return itineraryService.getTravelersForItinerary(itineraryId);
    }

    @PostMapping("/{itineraryId}/traveler")
    public Long saveTraveler(@PathVariable Long itineraryId, @RequestBody TravelerDto traveler) {
        Itinerary itinerary = accessGuard.requireItinerary(itineraryId);
        if (traveler.getId() != null) {
            requireTravelerInItinerary(traveler.getId(), itinerary);
        }
        return itineraryService.saveTravelerToItinerary(itineraryId, traveler);
    }

    @DeleteMapping("/{itineraryId}/traveler/{travelerId}")
    public void removeTraveler(@PathVariable Long itineraryId, @PathVariable Long travelerId) {
        requireTravelerInItinerary(travelerId, accessGuard.requireItinerary(itineraryId));
        itineraryService.removeTravelerFromItinerary(itineraryId, travelerId);
    }

    /**
     * Converts legacy HTML font size attribute to proper CSS font-size
     * Handles: 1=Small, 3=Normal, 5=Large, 7=Huge
     * 
     * @param html The HTML string containing font tags
     * @return HTML with font tags converted to span tags with proper CSS
     */
    private String convertFontSizeToCss(String html) {
        // Map for the specific font sizes used in the application
        // 1=Small, 3=Normal, 5=Large, 7=Huge
        java.util.Map<String, String> sizeMap = java.util.Map.of(
                "1", "0.875em", // Small
                "3", "1em", // Normal
                "5", "1.5em", // Large
                "7", "2em" // Huge
        );

        // Replace each size value with proper em values
        for (java.util.Map.Entry<String, String> entry : sizeMap.entrySet()) {
            String size = entry.getKey();
            String cssSize = entry.getValue();

            // <font size="X" color="...">
            html = html.replaceAll("<font size=\"" + size + "\" color=\"([^\"]+)\">",
                    "<span style=\"font-size: " + cssSize + "; color: $1;\">");

            // <font color="..." size="X">
            html = html.replaceAll("<font color=\"([^\"]+)\" size=\"" + size + "\">",
                    "<span style=\"color: $1; font-size: " + cssSize + ";\">");

            // <font size="X">
            html = html.replaceAll("<font size=\"" + size + "\">",
                    "<span style=\"font-size: " + cssSize + ";\">");
        }

        return html;
    }

    /**
     * Helper method to generate cleaned HTML for PDF rendering
     * 
     * @param id The itinerary ID
     * @return Cleaned HTML string ready for PDF conversion
     * @throws Exception if HTML generation fails
     */
    private String generatePdfHtml(Long id) throws Exception {
        ItineraryDto itinerary = itineraryService.getItineraryById(id);
        User user = userService.getUserByUsername(itinerary.getAgent());
        List<DateDto> dates = new ArrayList<>(itinerary.getDates());
        dates.sort(Comparator.comparing(DateDto::getDate));
        itinerary.setDates(dates);

        // Attachment links in the PDF go through the itinerary's share token, so they keep
        // working after the PDF is downloaded or sent (signed URLs expire in 15 minutes)
        String shareToken = itineraryService.generateShareableToken(id);

        // Collect all DateItemDtos for all dates in the itinerary
        List<DateItemDto> allDateItemDtos = new ArrayList<>();
        for (DateDto date : dates) {
            List<DateItemDto> dateItems = dateItemService.getDateItemsByDate(date.getId());
            for (DateItemDto dto : dateItems) {
                if (dto.getImageNames() != null && !dto.getImageNames().isEmpty()) {
                    for (String imageName : dto.getImageNames()) {
                        try {
                            // Use compressed image data URLs instead of signed URLs
                            // Max width 1800px to maintain original size, 60% JPEG quality for compression
                            String compressedDataUrl = gcsImageService.getCompressedImageDataUrl(imageName, 1800, 0.6f);
                            if (compressedDataUrl != null) {
                                dto.getImageUrls().add(compressedDataUrl);
                            }
                        } catch (Exception e) {
                            System.err.println("Warning: Failed to compress image: " + imageName);
                        }
                    }
                }

                if (dto.getPdfName() != null && !dto.getPdfName().isEmpty()) {
                    dto.setPdfUrl(backendUrl() + "/api/itineraries/share/" + shareToken + "/attachments/" + dto.getId());
                }

                allDateItemDtos.add(dto);
            }
        }
        allDateItemDtos.sort(Comparator.comparing(DateItemDto::getPriority));

        if (itinerary.getImageName() != null) {
            // Use compressed cover image (max 2000px width to maintain size, 65% quality)
            String compressedCoverUrl = gcsImageService.getCompressedImageDataUrl(itinerary.getImageName(), 2000,
                    0.65f);
            if (compressedCoverUrl != null) {
                itinerary.setCoverImageUrl(compressedCoverUrl);
            }
        }

        InputStream imgStream = getClass().getClassLoader().getResourceAsStream("static/img/edge-fade.png");
        byte[] imgBytes = imgStream.readAllBytes();
        String edgeFadeUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(imgBytes);

        // Get travelers for the itinerary
        List<Traveler> travelers = itineraryService.getTravelersForItinerary(id);

        // Render Thymeleaf template to HTML
        Context context = new Context();
        context.setVariable("itinerary", itinerary);
        context.setVariable("tripName", tripName(itinerary));
        context.setVariable("travelers", travelers);
        context.setVariable("dateItems", allDateItemDtos);
        context.setVariable("user", user);
        context.setVariable("edgeFadeUrl", edgeFadeUrl);
        addCoverVariables(context, itinerary, travelers,
                itineraryGlanceService.buildRoute(dates, allDateItemDtos));
        addPlannerVariables(context, user);
        String html = templateEngine.process("itinerary-pdf", context);

        // Clean up HTML for XML parsing
        html = html.replace("&nbsp;", "&#160;");

        // Convert legacy <font size> to proper CSS (size 1-7 scale)
        html = convertFontSizeToCss(html);

        html = html.replaceAll("<font color=\"([^\"]+)\">",
                "<span style=\"color: $1;\">");
        html = html.replaceAll("</font>", "</span>");
        html = html.replaceAll("<br>", "<br/>");
        html = html.replaceAll("<BR>", "<br/>");
        html = html.replaceAll("\\r\\n", "\n").replaceAll("\\r", "\n");
        html = html.replace("<!doctype html>", "<!DOCTYPE html>");
        html = html.trim();
        if (html.startsWith("\uFEFF")) {
            html = html.substring(1);
        }

        return html;
    }

    /**
     * The trip's name for PDF titles and headings. New itineraries have no name until the planner
     * edits the title, so fall back to a neutral label instead of printing "null".
     */
    static String tripName(ItineraryDto itinerary) {
        String name = itinerary.getName();
        if (name == null || name.isBlank() || name.trim().equalsIgnoreCase("Insert Title Here")) {
            return "Your itinerary";
        }
        return name.trim();
    }

    /**
     * Helper method to generate the short "at a glance" itinerary: a day-by-day overview plus
     * one timeline card per day, built from the same date items as the full PDF.
     */
    private String generateGlanceHtml(Long id) throws Exception {
        ItineraryDto itinerary = itineraryService.getItineraryById(id);
        User user = userService.getUserByUsername(itinerary.getAgent());
        List<DateDto> dates = new ArrayList<>(itinerary.getDates());

        List<DateItemDto> dateItems = new ArrayList<>();
        for (DateDto date : dates) {
            dateItems.addAll(dateItemService.getDateItemsByDate(date.getId()));
        }

        List<ItineraryGlanceService.Day> days = itineraryGlanceService.buildDays(dates, dateItems);

        // Photos are embedded as compressed data URLs, like the full PDF: the trip's cover photo
        // on the first page and each day's first item photo on its card
        String coverPhoto = itinerary.getImageName() != null
                ? compressedImage(itinerary.getImageName(), 1600, 0.65f)
                : null;
        Map<Integer, String> dayPhotos = new HashMap<>();
        for (ItineraryGlanceService.Day day : days) {
            if (day.imageName() != null) {
                String photo = compressedImage(day.imageName(), 1400, 0.6f);
                if (photo != null) {
                    dayPhotos.put(day.number(), photo);
                }
            }
        }

        Context context = new Context();
        context.setVariable("itinerary", itinerary);
        context.setVariable("tripName", tripName(itinerary));
        context.setVariable("days", days);
        context.setVariable("route", itineraryGlanceService.buildRoute(dates, dateItems));
        context.setVariable("coverPhoto", coverPhoto);
        context.setVariable("dayPhotos", dayPhotos);
        addPlannerVariables(context, user);
        return templateEngine.process("itinerary-glance-pdf", context);
    }

    /** A GCS image as a compressed data URL, or null if it can't be loaded (the PDF still renders). */
    private String compressedImage(String imageName, int maxWidth, float quality) {
        try {
            return gcsImageService.getCompressedImageDataUrl(imageName, maxWidth, quality);
        } catch (Exception e) {
            System.err.println("Warning: Failed to compress image: " + imageName);
            return null;
        }
    }

    /** Planner name, initials and contact details, as shown on both PDF covers. */
    static void addPlannerVariables(Context context, User user) {
        String plannerName = user != null && user.getFullName() != null && !user.getFullName().isBlank()
                ? user.getFullName().trim()
                : null;
        context.setVariable("plannerName", plannerName);
        context.setVariable("plannerFirstName", plannerName == null ? "Your planner" : plannerName.split("\\s+")[0]);
        context.setVariable("plannerInitials", plannerName == null ? ""
                : java.util.Arrays.stream(plannerName.split("\\s+")).limit(2)
                        .map(part -> part.substring(0, 1).toUpperCase()).reduce("", String::concat));
        context.setVariable("plannerEmail", user != null ? user.getEmail() : null);
        context.setVariable("plannerPhone", user != null ? user.getPhoneNumber() : null);
    }

    /** Trip length, date range, route and traveler names for the full itinerary's cover page. */
    static void addCoverVariables(Context context, ItineraryDto itinerary, List<Traveler> travelers,
            List<ItineraryGlanceService.Stop> route) {
        LocalDate arrival = itinerary.getArrivalDate();
        LocalDate departure = itinerary.getDepartureDate();
        boolean hasRange = arrival != null && departure != null && !departure.isBefore(arrival);
        context.setVariable("tripDays", hasRange ? java.time.temporal.ChronoUnit.DAYS.between(arrival, departure) + 1 : null);
        context.setVariable("tripDates", tripDates(arrival, departure));
        context.setVariable("route", route);
        context.setVariable("travelerLine", travelerLine(travelers));
    }

    /** "September 15 – 24, 2027", "September 28 – October 5, 2026" or "December 28, 2026 – January 4, 2027". */
    static String tripDates(LocalDate arrival, LocalDate departure) {
        java.time.format.DateTimeFormatter full = java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);
        if (arrival == null && departure == null) {
            return null;
        }
        if (arrival == null || departure == null || departure.isBefore(arrival)) {
            return (arrival != null ? arrival : departure).format(full);
        }
        if (arrival.equals(departure)) {
            return arrival.format(full);
        }
        if (arrival.getYear() != departure.getYear()) {
            return arrival.format(full) + " – " + departure.format(full);
        }
        String start = arrival.format(java.time.format.DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH));
        String end = arrival.getMonth() == departure.getMonth()
                ? departure.format(java.time.format.DateTimeFormatter.ofPattern("d, yyyy", Locale.ENGLISH))
                : departure.format(full);
        return start + " – " + end;
    }

    /** Named travelers, lead first: "Thomas Pianta (lead), Anna Pianta". Null when none are named. */
    static String travelerLine(List<Traveler> travelers) {
        if (travelers == null) {
            return null;
        }
        List<String> names = new ArrayList<>();
        travelers.stream()
                .sorted(Comparator.comparing((Traveler t) -> !t.isLead()))
                .forEach(t -> {
                    String name = ((t.getFirstName() == null ? "" : t.getFirstName()) + " "
                            + (t.getLastName() == null ? "" : t.getLastName())).trim();
                    if (!name.isEmpty()) {
                        names.add(t.isLead() ? name + " (lead)" : name);
                    }
                });
        return names.isEmpty() ? null : String.join(", ", names);
    }

    private byte[] renderPdf(String html) {
        java.io.ByteArrayOutputStream pdfOutputStream = new java.io.ByteArrayOutputStream();
        PdfRendererBuilder builder = new PdfRendererBuilder();
        builder.withHtmlContent(html, null);
        // Both PDFs' covers use the brand fonts (Fraunces, DM Sans, Caveat)
        ItineraryGlanceService.registerBrandFonts(builder);
        builder.toStream(pdfOutputStream);
        builder.useFastMode();
        try {
            builder.run();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return pdfOutputStream.toByteArray();
    }

    @GetMapping("generate-pdf/{id}")
    public ResponseEntity<StreamingResponseBody> getPdf(@PathVariable Long id,
            @RequestParam(required = false, defaultValue = "false") boolean preview,
            @RequestParam(required = false, defaultValue = "full") String format) {
        System.out.println("=== getPdf called: id=" + id + ", preview=" + preview + ", format=" + format + " ===");
        accessGuard.requireItinerary(id);
        try {
            boolean glance = "glance".equalsIgnoreCase(format);
            String html = glance ? generateGlanceHtml(id) : generatePdfHtml(id);
            String disposition = preview ? "inline" : "attachment";

            // Generate PDF into byte array first (synchronously) to avoid async timeout
            byte[] pdfBytes = renderPdf(html);

            // Now stream the pre-generated bytes
            StreamingResponseBody stream = outputStream -> {
                try {
                    outputStream.write(pdfBytes);
                    outputStream.flush();
                } catch (Exception e) {
                    System.err.println("Failed to stream PDF bytes: " + e.getMessage());
                    e.printStackTrace();
                    throw new IOException("PDF streaming failed", e);
                }
            };

            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header("Content-Disposition",
                            disposition + "; filename=" + (glance ? "itinerary-at-a-glance.pdf" : "itinerary.pdf"))
                    .body(stream);
        } catch (Exception e) {
            System.err.println("Unexpected error in getPdf endpoint: " + e.getMessage());
            e.printStackTrace();
            StreamingResponseBody errorStream = outputStream -> {
                String errorMsg = "Error generating PDF: " + e.getMessage();
                outputStream.write(errorMsg.getBytes());
            };
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(errorStream);
        }
    }

    @PostMapping("generate-shareable-link/{id}")
    public ResponseEntity<Map<String, String>> generateShareableLink(@PathVariable Long id) {
        accessGuard.requireItinerary(id);
        try {
            String html = generatePdfHtml(id);
            byte[] pdfBytes = renderPdf(html);

            // Upload to GCS (overwrites if exists) - returns full path including subfolder
            String fileName = "itinerary-" + id + ".pdf";
            String fullPath = gcsPdfService.uploadPdfBytes(pdfBytes, fileName);

            // Permanent share URL keyed by the itinerary's random token, never its sequential id,
            // so links can't be guessed by counting through ids
            String shareableUrl = backendUrl() + "/api/itineraries/share/" + itineraryService.generateShareableToken(id);

            return ResponseEntity.ok(Map.of(
                    "shareableUrl", shareableUrl,
                    "fileName", fullPath));
        } catch (Exception e) {
            System.err.println("Failed to generate shareable link: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "Failed to generate shareable link: " + e.getMessage()));
        }
    }

    @GetMapping("/share/{token}")
    public ResponseEntity<Void> shareItinerary(@PathVariable String token) {
        Optional<Long> itineraryId = itineraryService.findItineraryIdByToken(token);
        if (itineraryId.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        // Construct full path to PDF in GCS (ItineraryPdfs subfolder)
        return redirectToSignedUrl("ItineraryPdfs/itinerary-" + itineraryId.get() + ".pdf");
    }

    @GetMapping("/share/{token}/attachments/{dateItemId}")
    public ResponseEntity<Void> shareAttachment(@PathVariable String token, @PathVariable Long dateItemId) {
        Optional<String> pdfName = itineraryService.findItineraryIdByToken(token)
                .flatMap(itineraryId -> dateItemService.getAttachmentNameForItinerary(dateItemId, itineraryId));
        if (pdfName.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        return redirectToSignedUrl(pdfName.get());
    }

    private ResponseEntity<Void> redirectToSignedUrl(String path) {
        try {
            // Generate a fresh signed URL (15 minutes is fine for immediate redirect)
            String signedUrl = gcsPdfService.getSignedUrl(path);
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(java.net.URI.create(signedUrl))
                    .build();
        } catch (Exception e) {
            System.err.println("Failed to redirect to shared PDF: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
    }

    /** A day id and itinerary id sent together must match, and the itinerary must be the caller's. */
    private void requireDateInItinerary(Long dateId, Long itineraryId) {
        Date date = accessGuard.requireDate(dateId);
        if (!date.getItinerary().getId().equals(itineraryId)) {
            throw AccessGuard.forbidden("That day belongs to another itinerary");
        }
    }

    private static void requireTravelerInItinerary(Long travelerId, Itinerary itinerary) {
        boolean belongs = itinerary.getTravelers() != null && itinerary.getTravelers().stream()
                .anyMatch(t -> travelerId.equals(t.getId()));
        if (!belongs) {
            throw AccessGuard.forbidden("That traveler belongs to another itinerary");
        }
    }

    private static String backendUrl() {
        String backendUrl = System.getenv("BACKEND_URL");
        return backendUrl == null || backendUrl.isEmpty() ? "http://localhost:8080" : backendUrl;
    }
}
