package com.travelagent.app.services;

import com.travelagent.app.models.User;
import com.travelagent.app.security.AccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.travelagent.app.dto.SupplierDto;
import com.travelagent.app.models.Supplier;
import com.travelagent.app.repositories.SupplierRepository;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

@Service
public class SupplierService {

    private final SupplierRepository supplierRepository;

    public SupplierService(
            SupplierRepository supplierRepository) {
        this.supplierRepository = supplierRepository;
    }

    public List<SupplierDto> getAllSuppliers() {
        List<Supplier> allSuppliers = supplierRepository.findAllActive();
        List<Supplier> sortedSuppliers = allSuppliers.stream()
                .sorted((supplier1, supplier2) -> supplier1.getName().compareTo(supplier2.getName()))
                .toList();

        List<SupplierDto> sortedSupplierDtos = sortedSuppliers.stream()
                .map(this::mapToSupplierDto)
                .toList();
        return sortedSupplierDtos;
    }

    public List<String> getAllSupplierCompanies() {
        List<Supplier> allSuppliers = supplierRepository.findAllActive();
        return allSuppliers.stream()
                .sorted((supplier1, supplier2) -> supplier1.getName().compareTo(supplier2.getName()))
                .map(Supplier::getCompany)
                .toList();
    }

    public SupplierDto getBySupplierCompany(String company) {
        Optional<Supplier> supplierOpt = supplierRepository.findByCompany(company);
        if (supplierOpt.isPresent()) {
            return mapToSupplierDto(supplierOpt.get());
        } else {
            throw new RuntimeException("Supplier not found with company: " + company);
        }
    }

    /**
     * Adds a supplier, or updates the one with the same company name. A new supplier records
     * this user as its creator and takes the given country (or the planner's only country).
     * An existing one may only be changed by its creator or a Manager/Developer.
     */
    public Long saveSupplier(SupplierDto supplier, User actor) {
        Optional<Supplier> existingSupplier = supplierRepository.findByCompany(supplier.getCompany());
        if (existingSupplier.isPresent()) {
            Supplier existing = existingSupplier.get();
            if (!AccessGuard.canEditShared(actor, existing.getCreatedBy())) {
                throw AccessGuard.forbidden("Only the planner who added this supplier, or a manager, can change it");
            }
            existing.setName(supplier.getName());
            existing.setNumber(supplier.getNumber());
            existing.setEmail(supplier.getEmail());
            existing.setUrl(supplier.getUrl());
            if (supplier.getCountry() != null && !supplier.getCountry().isBlank()) {
                existing.setCountry(supplier.getCountry().trim());
            }
            return supplierRepository.save(existing).getId();
        }
        Supplier supplierToSave = mapToSupplier(supplier);
        supplierToSave.setId(null);
        supplierToSave.setCreatedBy(actor.getUsername());
        String country = supplier.getCountry();
        if ((country == null || country.isBlank()) && actor.getCountries() != null
                && actor.getCountries().size() == 1) {
            country = actor.getCountries().iterator().next();
        }
        supplierToSave.setCountry(country == null || country.isBlank() ? null : country.trim());
        return supplierRepository.save(supplierToSave).getId();
    }

    /** Loads a supplier, removed ones included; 404 when missing. */
    public Supplier findAnyById(Long id) {
        return supplierRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Supplier not found"));
    }

    public Supplier mapToSupplier(SupplierDto supplier) {
        Supplier supplierToSave = new Supplier();
        supplierToSave.setId(supplier.getId());
        supplierToSave.setCompany(supplier.getCompany());
        supplierToSave.setName(supplier.getName());
        supplierToSave.setNumber(supplier.getNumber());
        supplierToSave.setEmail(supplier.getEmail());
        supplierToSave.setUrl(supplier.getUrl());
        return supplierToSave;
    }

    public SupplierDto mapToSupplierDto(Supplier supplier) {
        SupplierDto supplierDto = new SupplierDto();
        supplierDto.setId(supplier.getId());
        supplierDto.setCompany(supplier.getCompany());
        supplierDto.setName(supplier.getName());
        supplierDto.setNumber(supplier.getNumber());
        supplierDto.setEmail(supplier.getEmail());
        supplierDto.setUrl(supplier.getUrl());
        supplierDto.setCountry(supplier.getCountry());
        supplierDto.setCreatedBy(supplier.getCreatedBy());
        return supplierDto;
    }

    public void removeSupplier(Long id) {
        // Soft delete: mark the supplier as deleted instead of actually deleting it
        Optional<Supplier> supplierOpt = supplierRepository.findById(id);
        if (supplierOpt.isPresent()) {
            Supplier supplier = supplierOpt.get();
            supplier.setDeleted(true);
            supplierRepository.save(supplier);
        } else {
            throw new RuntimeException("Supplier not found with ID: " + id);
        }
    }

    public void restoreSupplier(Long id) {
        // Restore a soft-deleted supplier
        Optional<Supplier> supplierOpt = supplierRepository.findById(id);
        if (supplierOpt.isPresent()) {
            Supplier supplier = supplierOpt.get();
            supplier.setDeleted(false);
            supplierRepository.save(supplier);
        } else {
            throw new RuntimeException("Supplier not found with ID: " + id);
        }
    }
}
