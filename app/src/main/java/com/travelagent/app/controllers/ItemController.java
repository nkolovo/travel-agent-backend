package com.travelagent.app.controllers;

import com.travelagent.app.models.Item;
import com.travelagent.app.models.User;
import com.travelagent.app.security.AccessGuard;

import com.travelagent.app.dto.ItemDto;
import com.travelagent.app.services.ItemService;
import com.travelagent.app.services.GcsImageService;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/items")
public class ItemController {

    private final ItemService itemService;

    @Autowired
    private GcsImageService gcsImageService;

    private final AccessGuard accessGuard;

    public ItemController(ItemService itemService, AccessGuard accessGuard) {
        this.itemService = itemService;
        this.accessGuard = accessGuard;
    }

    /**
     * Planners get their own items, items in the countries they cover and untagged ones;
     * Managers and Developers get all. Each says whether the caller may change it.
     */
    @GetMapping
    public List<ItemDto> getAllItems() {
        User user = accessGuard.currentUser();
        return itemService.getAllItems().stream()
                .filter(item -> AccessGuard.canSeeShared(user, item.getCountry(), item.getCreatedBy()))
                .peek(item -> item.setEditable(AccessGuard.canEditShared(user, item.getCreatedBy())))
                .toList();
    }

    /** Adds an item, or changes one (only its creator or a Manager/Developer may). */
    @PostMapping("/save")
    public Long saveItem(@RequestBody ItemDto item) {
        User user = accessGuard.currentUser();
        if (!AccessGuard.canUseCountry(user, item.getCountry())) {
            throw AccessGuard.forbidden("Items can only be in your countries: "
                    + String.join(", ", user.getCountries()));
        }
        return itemService.saveItem(item, user);
    }

    @PostMapping("/remove/{id}")
    public void removeItem(@PathVariable Long id) {
        requireEditable(id);
        itemService.removeItem(id);
    }

    @PostMapping("/restore/{id}")
    public void restoreItem(@PathVariable Long id) {
        requireEditable(id);
        itemService.restoreItem(id);
    }

    private void requireEditable(Long id) {
        Item item = itemService.findAnyById(id);
        if (!AccessGuard.canEditShared(accessGuard.currentUser(), item.getCreatedBy())) {
            throw AccessGuard.forbidden("Only the planner who added this item, or a manager, can change it");
        }
    }

    @PostMapping("/{id}/upload-image")
    public ResponseEntity<String> uploadImages(
            @PathVariable Long id,
            @RequestParam(value = "files", required = false) MultipartFile[] files,
            @RequestParam(value = "file", required = false) MultipartFile singleFile) {

        // Handle both single file and multiple files
        requireEditable(id);
        MultipartFile[] filesToProcess;

        if (files != null && files.length > 0) {
            filesToProcess = files;
        } else if (singleFile != null) {
            filesToProcess = new MultipartFile[] { singleFile };
        } else {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body("No files provided. Use 'files' parameter for multiple files or 'file' for single file.");
        }

        // Debug logging
        System.out.println("=== UPLOAD DEBUG INFO ===");
        System.out.println("Item ID: " + id);
        System.out.println("Raw 'files' parameter: " + (files != null ? files.length + " files" : "null"));
        System.out.println("Raw 'file' parameter: " + (singleFile != null ? "1 file" : "null"));
        System.out.println("Files to process: " + filesToProcess.length);
        for (int i = 0; i < filesToProcess.length; i++) {
            System.out.println("File " + (i + 1) + ": " + filesToProcess[i].getOriginalFilename() +
                    " (size: " + filesToProcess[i].getSize() + " bytes)");
        }

        try {
            // Validate all files are images
            for (MultipartFile file : filesToProcess) {
                String contentType = file.getContentType();
                if (contentType == null || !contentType.startsWith("image/")) {
                    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                            .body("Invalid file type! Only images allowed: " + file.getOriginalFilename());
                }
            }

            // Prepare filenames array
            String[] fileNames = new String[filesToProcess.length];
            for (int i = 0; i < filesToProcess.length; i++) {
                fileNames[i] = filesToProcess[i].getOriginalFilename();
                System.out.println("Processing file: " + fileNames[i]);
            }

            // Filter out files that already exist and prepare lists for upload
            MultipartFile[] filesToUpload = new MultipartFile[filesToProcess.length];
            String[] fileNamesToUpload = new String[filesToProcess.length];
            int uploadCount = 0;

            for (int i = 0; i < filesToProcess.length; i++) {
                boolean exists = gcsImageService.doesImageExist(fileNames[i]);
                System.out.println("File " + fileNames[i] + " exists in GCS: " + exists);
                if (!exists) {
                    filesToUpload[uploadCount] = filesToProcess[i];
                    fileNamesToUpload[uploadCount] = fileNames[i];
                    uploadCount++;
                    System.out.println("Will upload: " + fileNames[i]);
                } else {
                    System.out.println("Skipping existing file: " + fileNames[i]);
                }
            }

            System.out.println("Total files to upload: " + uploadCount);

            // Upload new files to GCS if any
            Set<String> uploadedFiles = new HashSet<>();
            if (uploadCount > 0) {
                System.out.println("Uploading " + uploadCount + " new files...");
                // Create arrays with only the files to upload
                MultipartFile[] actualFilesToUpload = new MultipartFile[uploadCount];
                String[] actualFileNamesToUpload = new String[uploadCount];
                System.arraycopy(filesToUpload, 0, actualFilesToUpload, 0, uploadCount);
                System.arraycopy(fileNamesToUpload, 0, actualFileNamesToUpload, 0, uploadCount);

                uploadedFiles = gcsImageService.uploadMultipleImages(actualFilesToUpload, actualFileNamesToUpload);
                System.out.println("Successfully uploaded: " + uploadedFiles);
            } else {
                System.out.println("No new files to upload - all files already exist");
            }

            // Save all file names to the item (both newly uploaded and existing)
            ItemDto item = itemService.getItemById(id);

            // Just add the new filenames - don't remove existing ones
            for (String fileName : fileNames) {
                item.getImageNames().add(fileName);
                System.out.println("Added file reference: " + fileName);
            }

            itemService.saveItem(item, accessGuard.currentUser());

            System.out.println("Final imageNames for item: " + item.getImageNames());

            // Check for files in database that are missing from GCS
            Set<String> missingFiles = new HashSet<>();
            for (String imageName : item.getImageNames()) {
                if (!gcsImageService.doesImageExist(imageName)) {
                    missingFiles.add(imageName);
                }
            }

            if (!missingFiles.isEmpty()) {
                System.out.println("WARNING: Files in database but missing from GCS: " + missingFiles);
                System.out.println("You may need to re-upload these files or clean up the database references");
            }

            System.out.println("Frontend only sent " + filesToProcess.length
                    + " file(s). If you selected more, check your frontend upload logic.");

            String message = String.format("Successfully processed %d images (%d uploaded, %d already existed)",
                    filesToProcess.length, uploadedFiles.size(), filesToProcess.length - uploadedFiles.size());
            return ResponseEntity.ok(message);

        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Error uploading images: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body("Invalid request: " + e.getMessage());
        }
    }

    @GetMapping("/countries")
    public List<String> getCountries() {
        // Planners with countries set only pick from those
        User user = accessGuard.currentUser();
        return itemService.getCountries().stream()
                .filter(country -> AccessGuard.canUseCountry(user, country))
                .toList();
    }

    @GetMapping("/locations")
    public List<String> getLocations() {
        return locationsByCountry().stream().map(LocationDto::name).sorted().distinct().toList();
    }

    public record LocationDto(String name, String country) {
    }

    /** Locations with their country, limited to the planner's countries when they have any. */
    @GetMapping("/locations/by-country")
    public List<LocationDto> locationsByCountry() {
        User user = accessGuard.currentUser();
        return itemService.getLocationEntities().stream()
                .filter(location -> location.getCountry() != null)
                .map(location -> new LocationDto(location.getName(), location.getCountry().getName()))
                .filter(location -> AccessGuard.canUseCountry(user, location.country()))
                .sorted(java.util.Comparator.comparing(LocationDto::name))
                .toList();
    }

    /** New countries are added by Managers and Developers, who also assign them to planners. */
    @PostMapping("/add/country/{name}")
    public void addCountry(@PathVariable String name) {
        accessGuard.requireManager();
        itemService.addCountry(name);
    }

    @PostMapping("/add/location/{country}/{location}")
    public void addLocation(@PathVariable String country, @PathVariable String location) {
        if (!AccessGuard.canUseCountry(accessGuard.currentUser(), country)) {
            throw AccessGuard.forbidden("You can only add locations in your countries");
        }
        itemService.addLocation(country, location);
    }

}
