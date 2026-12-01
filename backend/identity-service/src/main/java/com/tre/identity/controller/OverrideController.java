package com.tre.identity.controller;

import com.tre.identity.service.OverrideService;
import com.tre.identity.service.OverrideService.OverrideRequest;
import com.tre.identity.service.OverrideService.OverrideResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/overrides")
class OverrideController {

    record OverrideBody(
            @NotBlank @Size(max = 60) String supervisorUsername,
            @NotBlank @Size(max = 128) String supervisorPassword,
            @NotBlank @Pattern(regexp = "LINE_DISCOUNT|BILL_DISCOUNT|INVOICE_VOID|RETURN_WITHOUT_BILL|RETURN_OUTSIDE_WINDOW|CASH_REFUND_ABOVE_LIMIT") String action,
            @NotBlank @Size(max = 30) String referenceType,
            @NotBlank @Size(max = 60) String referenceId,
            @NotNull @Positive Long locationId,
            @DecimalMin("0") BigDecimal requestedValue,
            @NotBlank @Size(max = 30) String reasonCode) {
    }

    private final OverrideService service;

    OverrideController(OverrideService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    OverrideResponse grant(@Valid @RequestBody OverrideBody body) {
        return service.grant(new OverrideRequest(body.supervisorUsername(), body.supervisorPassword(), body.action(),
                body.referenceType(), body.referenceId(), body.locationId(), body.requestedValue(), body.reasonCode()));
    }
}
