package com.travelagent.app.controllers;

import com.travelagent.app.dto.SupplierDto;
import com.travelagent.app.services.SupplierService;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.models.Supplier;
import com.travelagent.app.models.User;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/suppliers")
public class SupplierController {

    private final SupplierService supplierService;

    private final AccessGuard accessGuard;

    public SupplierController(SupplierService supplierService, AccessGuard accessGuard) {
        this.accessGuard = accessGuard;
        this.supplierService = supplierService;
    }

    /** Planners get their own suppliers, those in their countries and untagged ones; Managers all. */
    @GetMapping
    public List<SupplierDto> getAllSuppliers() {
        User user = accessGuard.currentUser();
        return supplierService.getAllSuppliers().stream()
                .filter(supplier -> AccessGuard.canSeeShared(user, supplier.getCountry(), supplier.getCreatedBy()))
                .peek(supplier -> supplier.setEditable(AccessGuard.canEditShared(user, supplier.getCreatedBy())))
                .toList();
    }

    @GetMapping("/all-companies")
    public List<String> getAllSupplierCompanies() {
        return getAllSuppliers().stream().map(SupplierDto::getCompany).toList();
    }

    @GetMapping("/company/{company}")
    public SupplierDto getSupplier(@PathVariable String company) {
        SupplierDto supplier = supplierService.getBySupplierCompany(company);
        User user = accessGuard.currentUser();
        if (!AccessGuard.canSeeShared(user, supplier.getCountry(), supplier.getCreatedBy())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Supplier not found");
        }
        supplier.setEditable(AccessGuard.canEditShared(accessGuard.currentUser(), supplier.getCreatedBy()));
        return supplier;
    }

    @PostMapping("/save")
    /**
     * Adds a supplier, or updates the one with the same company name. Planners can only add
     * new suppliers; changing a shared one is for Managers and Developers.
     */
    public Long saveSupplier(@RequestBody SupplierDto supplier) {
        if (supplier.getCompany() == null || supplier.getCompany().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "company is required");
        }
        User user = accessGuard.currentUser();
        if (supplier.getCountry() != null && !supplier.getCountry().isBlank()
                && !AccessGuard.canUseCountry(user, supplier.getCountry())) {
            throw AccessGuard.forbidden("Suppliers can only be in your countries");
        }
        return supplierService.saveSupplier(supplier, user);
    }

    private void requireEditable(Long id) {
        Supplier supplier = supplierService.findAnyById(id);
        if (!AccessGuard.canEditShared(accessGuard.currentUser(), supplier.getCreatedBy())) {
            throw AccessGuard.forbidden("Only the planner who added this supplier, or a manager, can change it");
        }
    }

    @PostMapping("/remove/{id}")
    public void removeSupplier(@PathVariable Long id) {
        requireEditable(id);
        supplierService.removeSupplier(id);
    }

    @PostMapping("/restore/{id}")
    public void restoreSupplier(@PathVariable Long id) {
        requireEditable(id);
        supplierService.restoreSupplier(id);
    }

}
