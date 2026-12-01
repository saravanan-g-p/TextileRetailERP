package com.tre.organization.master;

import com.tre.organization.master.MasterDtos.ApprovalResolution;
import com.tre.organization.master.MasterDtos.ReplaceApprovalRulesRequest;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/approval-rules")
class ApprovalRuleController {

    private final ApprovalRuleService service;

    ApprovalRuleController(ApprovalRuleService service) {
        this.service = service;
    }

    @GetMapping
    List<ApprovalRule> list(@RequestParam(required = false) String documentType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on) {
        return service.list(documentType, on);
    }

    @GetMapping("/resolve")
    ApprovalResolution resolve(@RequestParam String documentType, @RequestParam BigDecimal amount,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on) {
        return service.resolve(documentType, amount, on);
    }

    @PutMapping("/{documentType}")
    @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
    List<ApprovalRule> replace(@PathVariable String documentType, @Valid @RequestBody ReplaceApprovalRulesRequest request) {
        return service.replace(documentType, request);
    }
}
