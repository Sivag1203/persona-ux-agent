package com.uxagent.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.uxagent.catalog.CatalogService;
import com.uxagent.catalog.CatalogService.Entry;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;
import com.uxagent.common.ApiErrors;

/** Persona and journey management: list, view, create, edit (new version), duplicate, activate/deactivate. */
@RestController
@RequestMapping("/api")
public class CatalogController {

    public record ActiveRequest(Boolean active) {
    }

    private final CatalogService catalog;
    private final CurrentUser user;

    public CatalogController(CatalogService catalog, CurrentUser user) {
        this.catalog = catalog;
        this.user = user;
    }

    @GetMapping("/personas")
    public List<Entry<PersonaDefinition>> personas(@RequestParam(defaultValue = "false") boolean includeInactive) {
        return catalog.listPersonas(includeInactive);
    }

    @GetMapping("/personas/{key}")
    public Entry<PersonaDefinition> persona(@PathVariable String key) {
        return catalog.personaEntry(key).orElseThrow(() -> ApiErrors.notFound("Persona " + key));
    }

    @PostMapping("/personas")
    @ResponseStatus(HttpStatus.CREATED)
    public Entry<PersonaDefinition> createPersona(@RequestBody PersonaDefinition p) {
        return catalog.createPersona(p, user.nameOr("system"));
    }

    @PutMapping("/personas/{key}")
    public Entry<PersonaDefinition> updatePersona(@PathVariable String key, @RequestBody PersonaDefinition p) {
        return catalog.updatePersona(key, p, user.nameOr("system"));
    }

    @PostMapping("/personas/{key}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public Entry<PersonaDefinition> duplicatePersona(@PathVariable String key) {
        return catalog.duplicatePersona(key, user.nameOr("system"));
    }

    @PostMapping("/personas/{key}/active")
    public Entry<PersonaDefinition> personaActive(@PathVariable String key, @RequestBody ActiveRequest r) {
        catalog.setActive("persona", key, required(r));
        return persona(key);
    }

    @GetMapping("/journeys")
    public List<Entry<JourneyDefinition>> journeys(@RequestParam(defaultValue = "false") boolean includeInactive) {
        return catalog.listJourneys(includeInactive);
    }

    @GetMapping("/journeys/{key}")
    public Entry<JourneyDefinition> journey(@PathVariable String key) {
        return catalog.journeyEntry(key).orElseThrow(() -> ApiErrors.notFound("Journey " + key));
    }

    @PostMapping("/journeys")
    @ResponseStatus(HttpStatus.CREATED)
    public Entry<JourneyDefinition> createJourney(@RequestBody JourneyDefinition j) {
        return catalog.createJourney(j, user.nameOr("system"));
    }

    @PutMapping("/journeys/{key}")
    public Entry<JourneyDefinition> updateJourney(@PathVariable String key, @RequestBody JourneyDefinition j) {
        return catalog.updateJourney(key, j, user.nameOr("system"));
    }

    @PostMapping("/journeys/{key}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public Entry<JourneyDefinition> duplicateJourney(@PathVariable String key) {
        return catalog.duplicateJourney(key, user.nameOr("system"));
    }

    @PostMapping("/journeys/{key}/active")
    public Entry<JourneyDefinition> journeyActive(@PathVariable String key, @RequestBody ActiveRequest r) {
        catalog.setActive("journey", key, required(r));
        return journey(key);
    }

    private static boolean required(ActiveRequest r) {
        if (r == null || r.active() == null) {
            throw ApiErrors.badRequest("active (true/false) is required");
        }
        return r.active();
    }
}
