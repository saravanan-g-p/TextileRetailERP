package com.tre.organization.organization;

import com.tre.organization.organization.OrganizationDtos.CreateGstRegistrationRequest;
import com.tre.organization.organization.OrganizationDtos.CreateOrganizationRequest;
import com.tre.organization.organization.OrganizationDtos.UpdateGstRegistrationRequest;
import com.tre.organization.organization.OrganizationDtos.UpdateOrganizationRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
class OrganizationController {

    private final OrganizationService service;

    OrganizationController(OrganizationService service) {
        this.service = service;
    }

    @GetMapping("/organization")
    OrganizationRow get() {
        return service.require();
    }

    @PostMapping("/organization")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    OrganizationRow create(@Valid @RequestBody CreateOrganizationRequest request) {
        return service.create(request);
    }

    @PutMapping("/organization")
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    OrganizationRow update(@Valid @RequestBody UpdateOrganizationRequest request) {
        return service.update(request);
    }

    @GetMapping("/gst-registrations")
    List<GstRegistrationRow> registrations() {
        return service.registrations();
    }

    @PostMapping("/gst-registrations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    GstRegistrationRow addRegistration(@Valid @RequestBody CreateGstRegistrationRequest request) {
        return service.addRegistration(request);
    }

    @PutMapping("/gst-registrations/{id}")
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    GstRegistrationRow updateRegistration(@PathVariable long id, @Valid @RequestBody UpdateGstRegistrationRequest request) {
        return service.updateRegistration(id, request);
    }
}
