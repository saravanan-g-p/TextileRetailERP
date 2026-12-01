package com.tre.organization.location;

import com.tre.organization.location.LocationDtos.ChangeStatusRequest;
import com.tre.organization.location.LocationDtos.CreateLocationRequest;
import com.tre.organization.location.LocationDtos.LocationResponse;
import com.tre.organization.location.LocationDtos.UpdateLocationRequest;
import com.tre.organization.organization.GstRegistrationRow;
import com.tre.organization.organization.OrganizationRow;
import com.tre.organization.organization.OrganizationService;
import com.tre.commons.time.BusinessClock;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/locations")
class LocationController {

    private final LocationService locations;
    private final OrganizationService organization;
    private final BusinessClock clock;

    LocationController(LocationService locations, OrganizationService organization, BusinessClock clock) {
        this.locations = locations;
        this.organization = organization;
        this.clock = clock;
    }

    @GetMapping
    List<LocationResponse> list(@RequestParam(required = false) String type, @RequestParam(required = false) String status,
            @RequestParam(required = false) String q) {
        return locations.list(type, status, q);
    }

    @GetMapping("/{id}")
    LocationResponse get(@PathVariable long id) {
        return locations.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    LocationResponse create(@Valid @RequestBody CreateLocationRequest request) {
        OrganizationRow org = organization.require();
        // One GSTIN, one state (Q1): every physical location uses the active registration and its state.
        GstRegistrationRow gst = organization.activeRegistration(clock.businessDate());
        return locations.create(org.id(), gst.id(), gst.stateCode(), request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    LocationResponse update(@PathVariable long id, @Valid @RequestBody UpdateLocationRequest request) {
        return locations.update(id, request);
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    LocationResponse changeStatus(@PathVariable long id, @Valid @RequestBody ChangeStatusRequest request) {
        return locations.changeStatus(id, request);
    }
}
