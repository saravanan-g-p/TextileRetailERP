package com.tre.inventory.reservation;

import com.tre.inventory.reservation.ReservationDtos.Availability;
import com.tre.inventory.reservation.ReservationDtos.AvailabilityRequest;
import com.tre.inventory.reservation.ReservationDtos.ExtendRequest;
import com.tre.inventory.reservation.ReservationDtos.ReleaseRequest;
import com.tre.inventory.reservation.ReservationDtos.Reservation;
import com.tre.inventory.reservation.ReservationDtos.ReserveRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reservation API used by sales (POS lines) and purchase (vendor returns). Create is idempotent by the source line
 * (refType, refId), so callers retry with the same body; release is idempotent too.
 */
@RestController
class ReservationController {

    private static final String RESERVERS = "hasAnyAuthority('POS_BILL','PURCHASE_RETURN_POST')";
    private final ReservationService reservations;

    ReservationController(ReservationService reservations) {
        this.reservations = reservations;
    }

    @PostMapping("/v1/reservations")
    @ResponseStatus(HttpStatus.OK)
    @PreAuthorize(RESERVERS)
    Reservation reserve(@Valid @RequestBody ReserveRequest request) {
        return reservations.reserve(request);
    }

    @GetMapping("/v1/reservations/{id}")
    @PreAuthorize("hasAnyAuthority('POS_BILL','PURCHASE_RETURN_POST','INVENTORY_VIEW')")
    Reservation get(@PathVariable long id) {
        return reservations.get(id);
    }

    @PostMapping("/v1/reservations/{id}/extend")
    @PreAuthorize(RESERVERS)
    Reservation extend(@PathVariable long id, @Valid @RequestBody(required = false) ExtendRequest request) {
        return reservations.extend(id, request == null ? null : request.ttlSeconds());
    }

    @PostMapping("/v1/reservations/{id}/release")
    @PreAuthorize(RESERVERS)
    Reservation release(@PathVariable long id, @Valid @RequestBody(required = false) ReleaseRequest request) {
        return reservations.release(id, request == null ? null : request.reason());
    }

    @PostMapping("/v1/availability")
    @PreAuthorize("hasAnyAuthority('POS_BILL','INVENTORY_VIEW','TRANSFER_REQUEST','PURCHASE_RETURN_POST')")
    List<Availability> availability(@Valid @RequestBody AvailabilityRequest request) {
        return reservations.availability(request.locationId(), request.variantIds());
    }
}
