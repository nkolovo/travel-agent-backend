package com.travelagent.app.services;

import com.travelagent.app.dto.DateDto;
import com.travelagent.app.dto.ItineraryDto;
import com.travelagent.app.dto.TravelerDto;
import com.travelagent.app.models.Client;
import com.travelagent.app.models.Date;
import com.travelagent.app.models.DateItem;
import com.travelagent.app.models.Itinerary;
import com.travelagent.app.models.Traveler;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.DateRepository;
import com.travelagent.app.repositories.ItineraryRepository;
import com.travelagent.app.repositories.TravelerRepository;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class ItineraryService {

    private final UserService userService;
    private final ClientService clientService;

    private final ItineraryRepository itineraryRepository;
    private final DateRepository dateRepository;
    private final DateItemRepository dateItemRepository;
    private final TravelerRepository travelerRepository;

    @Autowired
    private GcsImageService gcsImageService;

    public ItineraryService(UserService userService, ClientService clientService,
            ItineraryRepository itineraryRepository, DateRepository dateRepository,
            DateItemRepository dateItemRepository, TravelerRepository travelerRepository) {
        this.userService = userService;
        this.clientService = clientService;
        this.itineraryRepository = itineraryRepository;
        this.dateRepository = dateRepository;
        this.dateItemRepository = dateItemRepository;
        this.travelerRepository = travelerRepository;
    }

    public List<ItineraryDto> getAllItineraries() {
        return itineraryRepository.findAllByOrderByEditedDateDesc();
    }

    public List<ItineraryDto> getItinerariesByFilters(String reservationNumber, String leadName) {
        if (reservationNumber != null && leadName != null) {
            return itineraryRepository.findByReservationNumberIgnoreCaseAndLeadNameContainingIgnoreCase(
                    reservationNumber,
                    leadName);
        } else if (reservationNumber != null) {
            return itineraryRepository.findByReservationNumberIgnoreCase(reservationNumber);
        } else if (leadName != null) {
            return itineraryRepository.findByLeadNameContainingIgnoreCase(leadName);
        } else {
            return itineraryRepository.findAllDtos();
        }
    }

    public ItineraryDto getItineraryById(Long id) {
        Optional<ItineraryDto> itineraryDtoOpt = itineraryRepository.findByIdDto(id);
        if (itineraryDtoOpt.isPresent()) {
            ItineraryDto itineraryDto = itineraryDtoOpt.get();
            List<Date> dates = dateRepository.findAllByItineraryId(id);
            List<DateDto> dateDtos = dates.stream()
                    .map(date -> {
                        DateDto dateDto = new DateDto();
                        dateDto.setId(date.getId());
                        dateDto.setName(date.getName());
                        dateDto.setLocation(date.getLocation());
                        dateDto.setDate(date.getDate());
                        dateDto.setPlannerNote(date.getPlannerNote());
                        return dateDto;
                    })
                    .toList();
            itineraryDto.setDates(dateDtos);
            // Derive the range from the days themselves, so itineraries whose stored
            // arrival/departure went stale before date edits recomputed them still show correctly
            LocalDate[] range = travelRange(dateDtos.stream().map(DateDto::getDate).toList());
            if (range != null) {
                itineraryDto.setArrivalDate(range[0]);
                itineraryDto.setDepartureDate(range[1]);
            }
            return itineraryDto;
        } else {
            throw new RuntimeException("Could not find itinerary with ID " + id);
        }
    }

    public Itinerary getEntityById(Long id) {
        return itineraryRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Itinerary not found"));
    }

    public String getLatestReservationNumber() {
        return itineraryRepository.findNewestReservationNumber();
    }

    public static final String DEFAULT_STATUS = "Active";
    /** Itineraries with this status are shared starting points that every planner can copy. */
    public static final String TEMPLATE_STATUS = "Template";
    public static final List<String> ALLOWED_STATUSES = List.of(
            "Active", "Sold", "Completed", "Cancelled", "Archived", "Template");

    /**
     * Old status names and what they became: Proposal was replaced by Active, and Canceled is
     * now spelled Cancelled. Saved rows are renamed at startup by StatusMigration; requests
     * that still send an old name (a dashboard tab open from before the change) are accepted.
     */
    public static final Map<String, String> RENAMED_STATUSES = Map.of(
            "Proposal", "Active",
            "Canceled", "Cancelled");

    /** Maps an old status name to its new one; any other value is returned unchanged. */
    public static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return DEFAULT_STATUS;
        }
        return RENAMED_STATUSES.getOrDefault(status, status);
    }

    public Map<HttpStatus, Long> createItinerary(ItineraryDto itineraryDto) {
        try {
            Itinerary itinerary = mapToItinerary(itineraryDto);
            itinerary.setStatus(normalizeStatus(itinerary.getStatus()));

            // Handle user relationship
            if (itineraryDto.getAgent() != null) {
                User user = userService.getUserByUsername(itineraryDto.getAgent());
                itinerary.setUser(user);
            }

            // Handle client relationship
            Client client = null;
            if (itineraryDto.getClientName() != null) {
                Client returningClient = clientService.getClientByName(itineraryDto.getClientName());
                if (returningClient != null) {
                    client = returningClient;
                    itinerary.setClient(returningClient);
                } else {
                    Client savedClient = clientService.saveClient(new Client(itineraryDto.getClientName()));
                    client = savedClient;
                    itinerary.setClient(savedClient);
                }
            }

            // Ensure that the dates list is initialized if not provided
            if (itinerary.getDates() == null) {
                itinerary.setDates(new ArrayList<>());
            }

            // Save the itinerary to the database
            Itinerary savedItinerary = itineraryRepository.save(itinerary);

            // Parse leadName and create lead traveler
            if (itineraryDto.getLeadName() != null && !itineraryDto.getLeadName().isEmpty()) {
                String leadName = itineraryDto.getLeadName();
                String[] parts = leadName.split("/");

                if (parts.length == 2) {
                    String lastName = parts[0].trim();
                    String firstName = parts[1].trim();

                    Traveler leadTraveler = new Traveler();
                    leadTraveler.setLastName(lastName);
                    leadTraveler.setFirstName(firstName);
                    leadTraveler.setLead(true);
                    leadTraveler.setItinerary(savedItinerary);

                    if (client != null) {
                        leadTraveler.setClient(client);
                    } else {
                        throw new RuntimeException("Client must be set to create lead traveler.");
                    }

                    travelerRepository.save(leadTraveler);
                }
            }

            return Map.of(HttpStatus.CREATED, savedItinerary.getId());
        } catch (Exception e) {
            return Map.of(HttpStatus.INTERNAL_SERVER_ERROR, -1L);
        }
    }

    /** Sets the dashboard status. Returns false when the status isn't one of ALLOWED_STATUSES. */
    public boolean updateStatus(Long itineraryId, String status) {
        if (status == null || status.isBlank()) {
            return false;
        }
        String normalized = normalizeStatus(status);
        if (!ALLOWED_STATUSES.contains(normalized)) {
            return false;
        }
        Itinerary itinerary = getEntityById(itineraryId);
        itinerary.setStatus(normalized);
        itineraryRepository.save(itinerary);
        return true;
    }

    /** Longest cover note that still fits the note card on the PDF cover. */
    public static final int COVER_NOTE_MAX_LENGTH = 120;

    /** Saves the PDF cover note; blank clears it so the PDF shows the default line. */
    public void updateCoverNote(Long itineraryId, String coverNote) {
        Itinerary itinerary = getEntityById(itineraryId);
        String trimmed = coverNote == null ? null : coverNote.trim();
        itinerary.setCoverNote(trimmed == null || trimmed.isEmpty() ? null : trimmed);
        itineraryRepository.save(itinerary);
    }

    /** Assigns an itinerary to another planner, who then sees it and appears on its PDFs. */
    public void reassignPlanner(Long itineraryId, User planner) {
        Itinerary itinerary = getEntityById(itineraryId);
        itinerary.setUser(planner);
        itinerary.setAgent(planner.getUsername());
        itineraryRepository.save(itinerary);
    }

    public void updateDocsSent(Long itineraryId, boolean docsSent) {
        Itinerary itinerary = getEntityById(itineraryId);
        itinerary.setDocsSent(docsSent);
        itineraryRepository.save(itinerary);
    }

    public ResponseEntity<String> updateItinerary(@RequestBody Map<String, Object> updates) {
        try {
            Long itineraryId = Long.valueOf((int) updates.get("itineraryId"));
            Itinerary itinerary = getEntityById(itineraryId);

            String title = (String) updates.get("title");
            String newLeadName = (String) updates.get("leadName");
            int tripCost = (int) updates.get("tripCost");
            int netCost = (int) updates.get("netCost");

            // Handle lead name change
            if (newLeadName != null && !newLeadName.equals(itinerary.getLeadName())) {
                handleLeadNameChange(itinerary, newLeadName);
            }

            itinerary.setName(title);
            itinerary.setLeadName(newLeadName);
            itinerary.setTripPrice(tripCost);
            itinerary.setNetPrice(netCost);
            itinerary.setEditedDate(LocalDateTime.now());

            itineraryRepository.save(itinerary);
            return ResponseEntity.ok("Itinerary updated successfully.");
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Error updating itinerary: " + e.getMessage());
        }
    }

    private void handleLeadNameChange(Itinerary itinerary, String newLeadName) {
        // Parse new lead name
        String[] parts = newLeadName.split("/");
        if (parts.length != 2)
            return;

        String newLastName = parts[0].trim();
        String newFirstName = parts[1].trim();

        // Update Client name to match new lead
        if (itinerary.getClient() != null) {
            itinerary.getClient().setName(newLeadName);
            clientService.saveClient(itinerary.getClient());
        }

        List<Traveler> travelers = itinerary.getTravelers();

        // Find current lead traveler
        Traveler currentLead = travelers.stream()
                .filter(Traveler::isLead)
                .findFirst()
                .orElse(null);

        // Check if new lead already exists as a traveler (not currently lead)
        Traveler existingTraveler = travelers.stream()
                .filter(t -> !t.isLead() &&
                        t.getLastName() != null && t.getLastName().equalsIgnoreCase(newLastName) &&
                        t.getFirstName() != null && t.getFirstName().equalsIgnoreCase(newFirstName))
                .findFirst()
                .orElse(null);

        List<Traveler> updatedTravelers = new ArrayList<>();

        if (currentLead != null) {
            currentLead.setLead(false);
            currentLead.setClient(null);
            updatedTravelers.add(currentLead);
            if (existingTraveler != null) {
                // New lead already exists: promote new one
                existingTraveler.setLead(true);
                existingTraveler.setClient(itinerary.getClient());
                updatedTravelers.add(existingTraveler);
            } else {
                // Create new lead traveler
                Traveler newLead = new Traveler();
                newLead.setLastName(newLastName);
                newLead.setFirstName(newFirstName);
                newLead.setLead(true);
                newLead.setItinerary(itinerary);
                if (itinerary.getClient() != null) {
                    newLead.setClient(itinerary.getClient());
                }
                updatedTravelers.add(newLead);
            }
            travelerRepository.saveAll(updatedTravelers);
        } else {
            throw new RuntimeException("No lead traveler found for itinerary ID " + itinerary.getId());
        }
    }

    /** The reservation number the next new itinerary should get, e.g. PG000042. */
    public String getNextReservationNumber() {
        String lastReservation = getLatestReservationNumber();
        if (lastReservation == null)
            return String.format("PG%06d", 1);

        int lastNumber = Integer.parseInt(lastReservation.replaceAll("^PG", ""));
        return String.format("PG%06d", lastNumber + 1);
    }

    /**
     * Creates a new itinerary that duplicates an existing one: its days, every item on them
     * (including customized items, images and attachments), travelers, notes, cover image and
     * prices. The copy gets the next reservation number, " (copy)" after its name, today's
     * creation date and the copying planner as agent. It starts over as Active (unsold)
     * with no travel docs sent and no share link.
     */
    @Transactional
    public ItineraryDto copyItinerary(Long sourceId, User copiedBy) {
        Itinerary source = getEntityById(sourceId);

        Itinerary copy = new Itinerary();
        copy.setName(source.getName() == null || source.getName().isBlank()
                ? source.getName()
                : source.getName() + " (copy)");
        User agent = copiedBy != null ? copiedBy : source.getUser();
        copy.setUser(agent);
        copy.setAgent(agent != null ? agent.getUsername() : source.getAgent());
        copy.setCreatedDate(LocalDate.now());
        copy.setEditedDate(LocalDateTime.now());
        copy.setReservationNumber(getNextReservationNumber());
        copy.setLeadName(source.getLeadName());
        copy.setNumTravelers(source.getNumTravelers());
        copy.setArrivalDate(source.getArrivalDate());
        copy.setDepartureDate(source.getDepartureDate());
        copy.setTripPrice(source.getTripPrice());
        copy.setNetPrice(source.getNetPrice());
        copy.setStatus(DEFAULT_STATUS);
        copy.setDocsSent(false);
        copy.setImageName(source.getImageName());
        copy.setNotes(source.getNotes());
        copy.setCoverNote(source.getCoverNote());
        copy.setClient(source.getClient());

        List<Date> copiedDates = new ArrayList<>();
        if (source.getDates() != null) {
            for (Date sourceDate : source.getDates()) {
                Date date = new Date();
                date.setName(sourceDate.getName());
                date.setLocation(sourceDate.getLocation());
                date.setDate(sourceDate.getDate());
                date.setPlannerNote(sourceDate.getPlannerNote());
                date.setItinerary(copy);
                for (DateItem sourceItem : sourceDate.getDateItems()) {
                    date.getDateItems().add(copyDateItem(sourceItem, date));
                }
                copiedDates.add(date);
            }
        }
        copy.setDates(copiedDates);

        List<Traveler> copiedTravelers = new ArrayList<>();
        if (source.getTravelers() != null) {
            for (Traveler sourceTraveler : source.getTravelers()) {
                Traveler traveler = new Traveler();
                traveler.setFirstName(sourceTraveler.getFirstName());
                traveler.setLastName(sourceTraveler.getLastName());
                traveler.setPassportNumber(sourceTraveler.getPassportNumber());
                traveler.setDateOfBirth(sourceTraveler.getDateOfBirth());
                traveler.setEmail(sourceTraveler.getEmail());
                traveler.setPhone(sourceTraveler.getPhone());
                traveler.setLead(sourceTraveler.isLead());
                traveler.setClient(sourceTraveler.getClient());
                traveler.setItinerary(copy);
                copiedTravelers.add(traveler);
            }
        }
        copy.setTravelers(copiedTravelers);

        // Days, their items and travelers are saved through the cascade
        Itinerary saved = itineraryRepository.save(copy);
        return getItineraryById(saved.getId());
    }

    private DateItem copyDateItem(DateItem source, Date date) {
        DateItem item = new DateItem();
        item.setDate(date);
        item.setItem(source.getItem());
        item.setSupplierCompany(source.getSupplierCompany());
        item.setSupplierName(source.getSupplierName());
        item.setSupplierNumber(source.getSupplierNumber());
        item.setSupplierEmail(source.getSupplierEmail());
        item.setSupplierUrl(source.getSupplierUrl());
        item.setCountry(source.getCountry());
        item.setLocation(source.getLocation());
        item.setCategory(source.getCategory());
        item.setName(source.getName());
        item.setDescription(source.getDescription());
        item.setRetailPrice(source.getRetailPrice());
        item.setNetPrice(source.getNetPrice());
        item.setNotes(source.getNotes());
        // Images and attachments are files in storage that the app never deletes,
        // so the copy can point at the same ones
        item.setPdfName(source.getPdfName());
        item.setImageNames(source.getImageNames() == null ? null : new HashSet<>(source.getImageNames()));
        item.setPriority(source.getPriority());
        return item;
    }

    public HttpStatus uploadItineraryImage(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        try {
            String contentType = file.getContentType();
            if (contentType == null || !contentType.startsWith("image/")) {
                return HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            }

            String fileName = file.getOriginalFilename();

            if (!gcsImageService.doesImageExist(fileName)) {
                // Upload to GCS
                gcsImageService.uploadImage(file, fileName);
            }

            // Save the file name in the itinerary
            Itinerary itinerary = getEntityById(id);
            itinerary.setImageName(fileName);
            itineraryRepository.save(itinerary);

            return HttpStatus.OK;
        } catch (IOException e) {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }

    public void deleteItinerary(Long id) {
        try {
            Itinerary itinerary = itineraryRepository.findById(id)
                    .orElseThrow(() -> new RuntimeException("Could not find itinerary with ID " + id));
            List<Date> itineraryDates = itinerary.getDates();
            List<DateItem> itineraryDateItems = itineraryDates.stream()
                    .flatMap(date -> date.getDateItems().stream())
                    .toList();
            dateItemRepository.deleteAll(itineraryDateItems);
            dateRepository.deleteAll(itineraryDates);
            travelerRepository.deleteAll(itinerary.getTravelers());
            itineraryRepository.deleteById(id);
            clientService.deleteClientIfOrphaned(itinerary.getClient());
        } catch (Exception e) {
            throw new RuntimeException("Could not delete itinerary with ID " + id + ", exception: " + e.getMessage());
        }
    }

    public Date addDateToItinerary(Long itineraryId, DateDto date) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new RuntimeException("Could not find itinerary with ID " + itineraryId));
        itinerary.setEditedDate(LocalDateTime.now());

        List<DateDto> existingDates = dateRepository.findAllDtosByItineraryId(itineraryId);
        existingDates.add(date);

        LocalDate minDate = existingDates.stream()
                .map(d -> LocalDate.parse(d.getDate()))
                .min(Comparator.naturalOrder())
                .get();
        LocalDate maxDate = existingDates.stream()
                .map(d -> LocalDate.parse(d.getDate()))
                .max(Comparator.naturalOrder())
                .get();
        itinerary.setArrivalDate(minDate);
        itinerary.setDepartureDate(maxDate);

        Date dateToSave = mapToDate(date);
        dateToSave.setItinerary(itinerary);
        return dateRepository.save(dateToSave);
    }

    public DateDto updateDateForItinerary(DateDto dateDto) {
        Date existingDate = dateRepository.findById(dateDto.getId())
                .orElseThrow(() -> new RuntimeException("Could not find date with ID " + dateDto.getId()));

        Itinerary itinerary = existingDate.getItinerary();
        itinerary.setEditedDate(LocalDateTime.now());
        // Recompute the trip's arrival/departure from every day, using the new value for the
        // day being edited. The PDF cover and dashboard read these fields, so they must follow
        // date edits in both directions (not only when a trip grows).
        List<String> dayDates = new ArrayList<>();
        for (DateDto d : dateRepository.findAllDtosByItineraryId(itinerary.getId())) {
            dayDates.add(d.getId() != null && d.getId().equals(dateDto.getId()) ? dateDto.getDate() : d.getDate());
        }
        if (dayDates.isEmpty()) {
            dayDates.add(dateDto.getDate());
        }
        applyTravelRange(itinerary, dayDates);
        itineraryRepository.save(itinerary);

        existingDate.setName(dateDto.getName());
        existingDate.setLocation(dateDto.getLocation());
        existingDate.setDate(dateDto.getDate());
        // Only overwrite when sent, so clients that don't know this field can't wipe it
        if (dateDto.getPlannerNote() != null) {
            existingDate.setPlannerNote(dateDto.getPlannerNote());
        }

        Date savedDate = dateRepository.save(existingDate);
        return mapToDateDto(savedDate);
    }

    public boolean removeDateFromItinerary(Long dateId, Long itineraryId) {
        try {
            itineraryRepository.findById(itineraryId).ifPresent(itinerary -> {
                // Get the date to be removed,
                // and update itinerary trip and net prices accordingly
                dateRepository.findById(dateId).ifPresent(date -> {
                    int dateItemsRetailTotal = 0;
                    int dateItemsNetTotal = 0;
                    for (DateItem di : date.getDateItems()) {
                        dateItemsRetailTotal += di.getRetailPrice();
                        dateItemsNetTotal += di.getNetPrice();
                    }
                    if (dateItemsRetailTotal > 0 || dateItemsNetTotal > 0) {
                        itinerary.setTripPrice(itinerary.getTripPrice() - dateItemsRetailTotal);
                        itinerary.setNetPrice(itinerary.getNetPrice() - dateItemsNetTotal);
                    }
                });
                // Remove the date
                itinerary.getDates().removeIf(date -> date.getId().equals(dateId));

                // Recompute arrival and departure dates if any dates remain
                List<Date> remainingDates = itinerary.getDates();
                if (!remainingDates.isEmpty()) {
                    LocalDate minDate = remainingDates.stream()
                            .map(d -> LocalDate.parse(d.getDate()))
                            .min(Comparator.naturalOrder())
                            .get();
                    LocalDate maxDate = remainingDates.stream()
                            .map(d -> LocalDate.parse(d.getDate()))
                            .max(Comparator.naturalOrder())
                            .get();
                    itinerary.setArrivalDate(minDate);
                    itinerary.setDepartureDate(maxDate);
                } else {
                    // No dates left, clear arrival/departure
                    itinerary.setArrivalDate(null);
                    itinerary.setDepartureDate(null);
                }

                itineraryRepository.save(itinerary);
            });
            return true;
        } catch (Exception e) {
            throw new RuntimeException("Could not remove date from itinerary, exception: " + e.getMessage());
        }
    }

    public boolean saveNotesToItinerary(Long itineraryId, String notes) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new RuntimeException("Could not find itinerary with ID " + itineraryId));
        itinerary.setNotes(notes);
        itinerary.setEditedDate(LocalDateTime.now());
        itineraryRepository.save(itinerary);
        return true;
    }

    public List<Traveler> getTravelersForItinerary(Long itineraryId) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new RuntimeException("Could not find itinerary with ID " + itineraryId));
        return itinerary.getTravelers();
    }

    public Long saveTravelerToItinerary(Long itineraryId, TravelerDto travelerDto) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new RuntimeException("Could not find itinerary with ID " + itineraryId));

        // Get existing traveler or create new one
        boolean existingTraveler = (travelerDto.getId() != null);
        Traveler traveler = existingTraveler
                ? travelerRepository.findById(travelerDto.getId())
                        .orElseThrow(
                                () -> new RuntimeException("Could not find traveler with ID " + travelerDto.getId()))
                : new Traveler();

        // Update traveler fields
        traveler.setFirstName(travelerDto.getFirstName());
        traveler.setLastName(travelerDto.getLastName());
        traveler.setDateOfBirth(travelerDto.getDateOfBirth());
        traveler.setEmail(travelerDto.getEmail());
        traveler.setPhone(travelerDto.getPhone());
        traveler.setPassportNumber(travelerDto.getPassportNumber());

        if (traveler.isLead() && traveler.getClient() != null) {
            // Update Client Email and phone to match lead traveler
            Client client = traveler.getClient();
            client.setEmail(traveler.getEmail());
            client.setPhone(traveler.getPhone());
            clientService.saveClient(client);
        }

        if (!existingTraveler)
            traveler.setItinerary(itinerary);

        return travelerRepository.save(traveler).getId();

    }

    public void removeTravelerFromItinerary(Long itineraryId, Long travelerId) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new RuntimeException("Could not find itinerary with ID " + itineraryId));
        Traveler traveler = travelerRepository.findById(travelerId)
                .orElseThrow(() -> new RuntimeException("Could not find traveler with ID " + travelerId));

        itinerary.getTravelers().removeIf(t -> t.getId().equals(travelerId));

        travelerRepository.delete(traveler);
        itineraryRepository.save(itinerary);
    }

    /** Earliest and latest day of a trip, or null when no day has a valid date. */
    static LocalDate[] travelRange(List<String> dayDates) {
        LocalDate min = null;
        LocalDate max = null;
        for (String raw : dayDates) {
            if (raw == null || raw.isBlank())
                continue;
            LocalDate d;
            try {
                d = LocalDate.parse(raw);
            } catch (Exception e) {
                continue;
            }
            if (min == null || d.isBefore(min))
                min = d;
            if (max == null || d.isAfter(max))
                max = d;
        }
        return min == null ? null : new LocalDate[] { min, max };
    }

    private static void applyTravelRange(Itinerary itinerary, List<String> dayDates) {
        LocalDate[] range = travelRange(dayDates);
        itinerary.setArrivalDate(range == null ? null : range[0]);
        itinerary.setDepartureDate(range == null ? null : range[1]);
    }

    private Itinerary mapToItinerary(ItineraryDto itineraryDto) {
        Itinerary itinerary = new Itinerary();
        itinerary.setId(itineraryDto.getId());
        itinerary.setName(itineraryDto.getName());
        itinerary.setAgent(itineraryDto.getAgent());
        itinerary.setCreatedDate(itineraryDto.getCreatedDate());
        itinerary.setEditedDate(itineraryDto.getEditedDate());
        itinerary.setDateSold(itineraryDto.getDateSold());
        itinerary.setReservationNumber(itineraryDto.getReservationNumber());
        itinerary.setLeadName(itineraryDto.getLeadName());
        itinerary.setNumTravelers(itineraryDto.getNumTravelers());
        itinerary.setArrivalDate(itineraryDto.getArrivalDate());
        itinerary.setDepartureDate(itineraryDto.getDepartureDate());
        itinerary.setTripPrice(itineraryDto.getTripPrice());
        itinerary.setStatus(itineraryDto.getStatus());
        itinerary.setDocsSent(itineraryDto.isDocsSent());
        itinerary.setImageName(itineraryDto.getImageName());
        itinerary.setNotes(itineraryDto.getNotes());
        return itinerary;
    }

    private Date mapToDate(DateDto dateDto) {
        Date date = new Date();
        date.setId(dateDto.getId());
        date.setName(dateDto.getName());
        date.setLocation(dateDto.getLocation());
        date.setDate(dateDto.getDate());
        return date;
    }

    public DateDto mapToDateDto(Date date) {
        DateDto dateDto = new DateDto();
        dateDto.setId(date.getId());
        dateDto.setName(date.getName());
        dateDto.setLocation(date.getLocation());
        dateDto.setDate(date.getDate());
        dateDto.setPlannerNote(date.getPlannerNote());
        return dateDto;
    }

    public String generateShareableToken(Long itineraryId) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new RuntimeException("Could not find itinerary with ID " + itineraryId));

        // Generate or return existing token
        if (itinerary.getShareableToken() == null || itinerary.getShareableToken().isEmpty()) {
            String token = UUID.randomUUID().toString();
            itinerary.setShareableToken(token);
            itineraryRepository.save(itinerary);
        }

        return itinerary.getShareableToken();
    }

    /** The itinerary id behind a public share token, if the token is valid. */
    public java.util.Optional<Long> findItineraryIdByToken(String token) {
        if (token == null || token.isBlank()) {
            return java.util.Optional.empty();
        }
        return itineraryRepository.findByShareableToken(token).map(Itinerary::getId);
    }

    public ItineraryDto getItineraryByToken(String token) {
        Itinerary itinerary = itineraryRepository.findByShareableToken(token)
                .orElseThrow(() -> new RuntimeException("Invalid or expired shareable link"));

        // Convert to DTO
        ItineraryDto dto = getItineraryById(itinerary.getId());
        return dto;
    }
}