package com.travelagent.app.controllers;

import com.travelagent.app.models.Client;
import com.travelagent.app.models.User;
import com.travelagent.app.security.AccessGuard;
import com.travelagent.app.security.Roles;
import com.travelagent.app.services.ClientService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Clients. Planners only see clients on their own itineraries; only Managers and Developers
 * delete. Responses carry the client's own details, never the itineraries linked to it.
 */
@RestController
@RequestMapping("/api/clients")
public class ClientController {

    public record ClientDto(Long id, String name, String email, String phone) {
        static ClientDto from(Client client) {
            return client == null ? null
                    : new ClientDto(client.getId(), client.getName(), client.getEmail(), client.getPhone());
        }
    }

    private final ClientService clientService;
    private final AccessGuard accessGuard;

    public ClientController(ClientService clientService, AccessGuard accessGuard) {
        this.clientService = clientService;
        this.accessGuard = accessGuard;
    }

    @GetMapping
    public List<ClientDto> getAllClients() {
        User user = accessGuard.currentUser();
        return clientService.getAllClients().stream()
                .filter(client -> canSee(user, client))
                .map(ClientDto::from)
                .toList();
    }

    @GetMapping("/{id}")
    public ClientDto getClientById(@PathVariable Long id) {
        return ClientDto.from(requireVisible(clientService.getClientById(id)));
    }

    @GetMapping("/name/{name}")
    public ClientDto getClientByName(@PathVariable String name) {
        return ClientDto.from(requireVisible(clientService.getClientByName(name)));
    }

    @PostMapping
    public ClientDto createClient(@RequestBody ClientDto client) {
        Client toSave = new Client(client.name());
        toSave.setEmail(client.email());
        toSave.setPhone(client.phone());
        return ClientDto.from(clientService.saveClient(toSave));
    }

    /** Managers and Developers only. Refused while itineraries still use the client. */
    @DeleteMapping("/{id}")
    public void deleteClient(@PathVariable Long id) {
        accessGuard.requireManager();
        Client client = clientService.getClientById(id);
        if (client == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found");
        }
        if (client.getItineraries() != null && !client.getItineraries().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This client still has itineraries. Delete or reassign those first.");
        }
        clientService.deleteClient(id);
    }

    private Client requireVisible(Client client) {
        if (client == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found");
        }
        if (!canSee(accessGuard.currentUser(), client)) {
            throw AccessGuard.forbidden("This client belongs to another planner");
        }
        return client;
    }

    private static boolean canSee(User user, Client client) {
        if (Roles.atLeast(AccessGuard.roleOf(user), Roles.MANAGER)) {
            return true;
        }
        return client.getItineraries() != null
                && client.getItineraries().stream().anyMatch(itinerary -> AccessGuard.owns(user, itinerary));
    }
}
