package com.travelagent.app.services;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.travelagent.app.repositories.ItineraryRepository;

/**
 * Brings saved itinerary statuses up to the current list at startup: Proposal becomes Active,
 * Canceled becomes Cancelled, and itineraries with no status get Active. Safe to run on every
 * start, since once the rows are renamed there is nothing left to change.
 */
@Component
public class StatusMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StatusMigration.class);

    private final ItineraryRepository itineraryRepository;

    public StatusMigration(ItineraryRepository itineraryRepository) {
        this.itineraryRepository = itineraryRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (Map.Entry<String, String> rename : ItineraryService.RENAMED_STATUSES.entrySet()) {
            int changed = itineraryRepository.renameStatus(rename.getKey(), rename.getValue());
            if (changed > 0) {
                log.info("Renamed status {} to {} on {} itineraries", rename.getKey(), rename.getValue(), changed);
            }
        }
        int filled = itineraryRepository.fillMissingStatus(ItineraryService.DEFAULT_STATUS);
        if (filled > 0) {
            log.info("Set status {} on {} itineraries that had none", ItineraryService.DEFAULT_STATUS, filled);
        }
    }
}
