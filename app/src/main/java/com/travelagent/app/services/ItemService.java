package com.travelagent.app.services;

import com.travelagent.app.models.User;
import com.travelagent.app.security.AccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.travelagent.app.dto.ItemDto;
import com.travelagent.app.models.Country;
import com.travelagent.app.models.Location;
import com.travelagent.app.models.Supplier;
import com.travelagent.app.models.Item;

import com.travelagent.app.repositories.ItemRepository;
import com.travelagent.app.repositories.LocationRepository;
import com.travelagent.app.repositories.CountryRepository;
import com.travelagent.app.repositories.SupplierRepository;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

@Service
public class ItemService {

    private final ItemRepository itemRepository;
    private final LocationRepository locationRepository;
    private final CountryRepository countryRepository;
    private final SupplierRepository supplierRepository;

    public ItemService(
            ItemRepository itemRepository,
            LocationRepository locationRepository,
            CountryRepository countryRepository,
            SupplierRepository supplierRepository) {
        this.itemRepository = itemRepository;
        this.locationRepository = locationRepository;
        this.countryRepository = countryRepository;
        this.supplierRepository = supplierRepository;
    }

    public List<ItemDto> getAllItems() {
        List<Item> allItems = itemRepository.findAllActive();
        return allItems.stream()
                .sorted((item1, item2) -> item1.getName().compareTo(item2.getName()))
                .map(this::convertToDto)
                .toList();
    }

    /**
     * Saves an item for this user. A new item records them as its creator. An existing one
     * keeps its creator, and only its creator or a Manager/Developer may change it. The
     * item's supplier is linked, but an existing supplier's details are only updated when
     * this user may edit that supplier too.
     */
    public Long saveItem(ItemDto item, User actor) {
        String createdBy = actor.getUsername();
        if (item.getId() != null) {
            Item existing = itemRepository.findById(item.getId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found"));
            if (!AccessGuard.canEditShared(actor, existing.getCreatedBy())) {
                throw AccessGuard.forbidden("Only the planner who added this item, or a manager, can change it");
            }
            createdBy = existing.getCreatedBy();
        }
        Item itemToSave = mapToItem(item, actor);
        itemToSave.setCreatedBy(createdBy);
        return itemRepository.save(itemToSave).getId();
    }

    /** Loads an item, removed ones included; 404 when missing. */
    public Item findAnyById(Long id) {
        return itemRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found"));
    }

    public Item mapToItem(ItemDto item, User actor) {
        Item itemToSave = new Item();
        itemToSave.setId(item.getId());
        itemToSave.setCountry(item.getCountry());
        itemToSave.setLocation(item.getLocation());
        itemToSave.setCategory(item.getCategory());
        itemToSave.setName(item.getName());
        itemToSave.setDescription(item.getDescription());
        itemToSave.setRetailPrice(item.getRetailPrice());
        itemToSave.setNetPrice(item.getNetPrice());
        itemToSave.setNotes(item.getNotes());
        if (item.getImageNames() != null && !item.getImageNames().isEmpty()) {
            itemToSave.setImageNames(item.getImageNames());
        }
        itemToSave.setDeleted(false);

        // Add supplier handling
        if (item.getSupplierCompany() != null && !item.getSupplierCompany().isEmpty()) {
            // Check if supplier already exists by company
            Optional<Supplier> existingSupplier = supplierRepository.findByCompany(item.getSupplierCompany());

            Supplier supplier;
            if (existingSupplier.isPresent()) {
                supplier = existingSupplier.get();
                // Update supplier info if provided, unless it's another planner's supplier
                if (actor == null || AccessGuard.canEditShared(actor, supplier.getCreatedBy())) {
                    supplier.setName(item.getSupplierName());
                    supplier.setNumber(item.getSupplierNumber());
                    supplier.setEmail(item.getSupplierEmail());
                    supplier.setUrl(item.getSupplierUrl());
                    supplier = supplierRepository.save(supplier);
                }
            } else {
                // Create new supplier
                supplier = new Supplier();
                supplier.setCompany(item.getSupplierCompany());
                supplier.setName(item.getSupplierName());
                supplier.setNumber(item.getSupplierNumber());
                supplier.setEmail(item.getSupplierEmail());
                supplier.setUrl(item.getSupplierUrl());
                supplier.setCountry(item.getCountry());
                supplier.setCreatedBy(actor != null ? actor.getUsername() : null);
                supplier = supplierRepository.save(supplier);
            }
            itemToSave.setSupplier(supplier);
        }

        return itemToSave;
    }

    public void removeItem(Long id) {
        // Soft delete: mark the item as deleted instead of actually deleting it
        Optional<Item> itemOpt = itemRepository.findById(id);
        if (itemOpt.isPresent()) {
            Item item = itemOpt.get();
            item.setDeleted(true);
            itemRepository.save(item);
        } else {
            throw new RuntimeException("Item not found with ID: " + id);
        }
    }

    public void restoreItem(Long id) {
        // Restore a soft-deleted item
        Optional<Item> itemOpt = itemRepository.findById(id);
        if (itemOpt.isPresent()) {
            Item item = itemOpt.get();
            item.setDeleted(false);
            itemRepository.save(item);
        } else {
            throw new RuntimeException("Item not found with ID: " + id);
        }
    }

    public ItemDto getItemById(Long id) {
        Optional<Item> itemOpt = itemRepository.findActiveById(id);
        if (itemOpt.isPresent()) {
            return convertToDto(itemOpt.get());
        } else {
            throw new RuntimeException("Could not find item with ID " + id);
        }
    }

    public Item getEntityById(Long id) {
        return itemRepository.findActiveById(id)
                .orElseThrow(() -> new RuntimeException("Item not found"));
    }

    public List<String> getCountries() {
        List<Country> countries = countryRepository.findAll();
        List<String> countryNames = countries.stream()
                .map(Country::getName)
                .sorted()
                .toList();
        return countryNames;
    }

    /** Every location with the country it's in. */
    public List<Location> getLocationEntities() {
        return locationRepository.findAll();
    }

    public List<String> getLocations() {
        List<Location> locations = locationRepository.findAll();
        List<String> locationNames = locations.stream()
                .map(Location::getName)
                .sorted()
                .toList();
        return locationNames;
    }

    public Long addCountry(String name) {
        Country country = new Country();
        country.setName(name);
        return countryRepository.save(country).getId();
    }

    public Long addLocation(String countryName, String locationName) {
        Location location = new Location();
        location.setName(locationName);
        Country country = countryRepository.findByName(countryName)
                .orElseThrow(() -> new RuntimeException("Country not found"));
        location.setCountry(country);
        return locationRepository.save(location).getId();
    }

    private ItemDto convertToDto(Item item) {
        ItemDto dto = toDto(item);
        dto.setCreatedBy(item.getCreatedBy());
        return dto;
    }

    private ItemDto toDto(Item item) {
        var supplier = item.getSupplier();
        return new ItemDto(
                item.getId(),
                item.getCountry(),
                item.getLocation(),
                item.getCategory(),
                item.getName(),
                item.getDescription(),
                item.getRetailPrice(),
                item.getNetPrice(),
                item.getImageNames(),
                supplier != null ? supplier.getCompany() : null,
                supplier != null ? supplier.getName() : null,
                supplier != null ? supplier.getNumber() : null,
                supplier != null ? supplier.getEmail() : null,
                supplier != null ? supplier.getUrl() : null,
                item.getNotes());
    }

}
