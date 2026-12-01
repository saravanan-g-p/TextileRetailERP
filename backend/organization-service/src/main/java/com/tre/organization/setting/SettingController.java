package com.tre.organization.setting;

import com.tre.organization.setting.SettingDtos.ChangeSettingRequest;
import com.tre.organization.setting.SettingDtos.DecisionRequest;
import com.tre.organization.setting.SettingDtos.EffectiveSettingResponse;
import com.tre.organization.setting.SettingDtos.SettingValueResponse;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/settings")
class SettingController {

    private final SettingService service;

    SettingController(SettingService service) {
        this.service = service;
    }

    @GetMapping("/definitions")
    List<SettingDefinition> definitions() {
        return service.definitions();
    }

    @GetMapping("/definitions/{key}")
    SettingDefinition definition(@PathVariable String key) {
        return service.definition(key);
    }

    @GetMapping("/values")
    List<SettingValueResponse> values(@RequestParam(required = false) String key, @RequestParam(required = false) String status,
            @RequestParam(required = false) String scopeType) {
        return service.values(key, status, scopeType);
    }

    @GetMapping("/values/{id}")
    SettingValueResponse value(@PathVariable long id) {
        return service.value(id);
    }

    @PostMapping("/values")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
    SettingValueResponse request(@Valid @RequestBody ChangeSettingRequest request) {
        return service.request(request);
    }

    @PostMapping("/values/{id}/approve")
    @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
    SettingValueResponse approve(@PathVariable long id, @Valid @RequestBody DecisionRequest request) {
        return service.approve(id, request.version(), request.reason());
    }

    @PostMapping("/values/{id}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
    void reject(@PathVariable long id, @Valid @RequestBody DecisionRequest request) {
        service.reject(id, request.version(), request.reason());
    }

    @GetMapping("/effective")
    EffectiveSettingResponse effective(@RequestParam String key,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Long locationId, @RequestParam(required = false) String role,
            @RequestParam(required = false) String category) {
        return service.effective(key, date, locationId, role, category);
    }
}
