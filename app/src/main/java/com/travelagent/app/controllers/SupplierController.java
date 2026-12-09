package com.travelagent.app.controllers;

import com.travelagent.app.dto.SupplierDto;
import com.travelagent.app.services.SupplierService;
import com.travelagent.app.security.AccessGuard;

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

    @GetMapping
    public List<SupplierDto> getAllSuppliers() {
        return supplierService.getAllSuppliers();
    }

    @GetMapping("/all-companies")
    public List<String> getAllSupplierCompanies() {
        return supplierService.getAllSupplierCompanies();
    }

    @GetMapping("/company/{company}")
    public SupplierDto getSupplier(@PathVariable String company) {
        return supplierService.getBySupplierCompany(company);
    }

    @PostMapping("/save")
    /**
     * Adds a supplier, or updates the one with the same company name. Planners can only add
     * new suppliers; changing a shared one is for Managers and Developers.
     */
    public Long saveSupplier(@RequestBody SupplierDto supplier) {
        if (!accessGuard.isManager()
                && (supplier.getId() != null || supplierService.companyExists(supplier.getCompany()))) {
            throw AccessGuard.forbidden("Only managers can change an existing supplier");
        }
        Long id = supplierService.saveSupplier(supplier);
        return id;
    }

    @PostMapping("/remove/{id}")
    public void removeSupplier(@PathVariable Long id) {
        accessGuard.requireManager();
        supplierService.removeSupplier(id);
    }

    @PostMapping("/restore/{id}")
    public void restoreSupplier(@PathVariable Long id) {
        accessGuard.requireManager();
        supplierService.restoreSupplier(id);
    }

}
