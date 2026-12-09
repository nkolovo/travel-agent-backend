package com.travelagent.app.services;

import com.travelagent.app.models.Item;
import com.travelagent.app.models.Supplier;
import com.travelagent.app.models.User;
import com.travelagent.app.repositories.DateItemRepository;
import com.travelagent.app.repositories.SupplierRepository;
import com.travelagent.app.repositories.UserRepository;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.Roles;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Fills in what country-based sharing needs, at startup:
 * <ul>
 * <li>A supplier with no country takes the most common country of its items. Suppliers with
 * no items stay untagged, which means every planner can see them.</li>
 * <li>On the first start (no account has any country yet), each Planner gets the countries
 * they have already put activities in. Managers adjust these on the Team page afterwards;
 * this step never runs again once any account has a country.</li>
 * </ul>
 * Items already carry a country. Items and suppliers added before ownership was tracked have
 * no creator, so only Managers and Developers can change or remove those.
 */
@Component
@Order(2) // after RoleMigration, so roles already have their new names
public class SharingBackfill implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SharingBackfill.class);

    private final SupplierRepository supplierRepository;
    private final UserRepository userRepository;
    private final DateItemRepository dateItemRepository;

    public SharingBackfill(SupplierRepository supplierRepository, UserRepository userRepository,
            DateItemRepository dateItemRepository) {
        this.supplierRepository = supplierRepository;
        this.userRepository = userRepository;
        this.dateItemRepository = dateItemRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        tagSuppliers();
        assignPlannerCountries();
    }

    void tagSuppliers() {
        int tagged = 0;
        for (Supplier supplier : supplierRepository.findAll()) {
            if (supplier.getCountry() != null || supplier.getItems() == null) {
                continue;
            }
            String country = mostCommonCountry(supplier.getItems());
            if (country != null) {
                supplier.setCountry(country);
                supplierRepository.save(supplier);
                tagged++;
            }
        }
        if (tagged > 0) {
            log.info("Tagged {} suppliers with the country of their items", tagged);
        }
    }

    static String mostCommonCountry(List<Item> items) {
        return items.stream()
                .map(Item::getCountry)
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(country -> !country.isEmpty())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet().stream()
                .max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    void assignPlannerCountries() {
        List<User> users = userRepository.findAll();
        boolean anyAssigned = users.stream().anyMatch(u -> u.getCountries() != null && !u.getCountries().isEmpty());
        if (anyAssigned) {
            return;
        }
        for (User user : users) {
            if (!Roles.PLANNER.equals(AccessGuard.roleOf(user))) {
                continue;
            }
            List<String> countries = dateItemRepository.findCountriesByAgent(user.getUsername());
            if (!countries.isEmpty()) {
                user.setCountries(new HashSet<>(countries.stream().map(String::trim).toList()));
                userRepository.save(user);
                log.info("Gave planner {} the countries {}", user.getUsername(), user.getCountries());
            }
        }
    }
}
