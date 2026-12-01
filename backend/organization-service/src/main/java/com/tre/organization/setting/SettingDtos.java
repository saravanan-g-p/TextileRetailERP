package com.tre.organization.setting;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import tools.jackson.databind.JsonNode;

public final class SettingDtos {

    private SettingDtos() {
    }

    public record SettingValueResponse(long id, String settingKey, String scopeType, String scopeRef, JsonNode value,
            LocalDate effectiveFrom, LocalDate effectiveTo, String status, String changeReason, String requestedBy,
            String approvedBy, int version) {

        static SettingValueResponse of(SettingValueRow r) {
            return new SettingValueResponse(r.id(), r.settingKey(), r.scopeType(), r.scopeRef(), r.value(), r.effectiveFrom(),
                    r.effectiveTo(), r.status(), r.changeReason(), r.requestedBy(), r.approvedBy(), r.version());
        }
    }

    public record ChangeSettingRequest(
            @NotBlank @Size(max = 100) String settingKey,
            @NotBlank @Pattern(regexp = "^(ORG|LOCATION|ROLE|CATEGORY)$") String scopeType,
            @Size(max = 40) String scopeRef,
            @NotNull JsonNode value,
            @NotNull LocalDate effectiveFrom,
            @NotBlank @Size(max = 300) String changeReason) {
    }

    public record DecisionRequest(@Size(max = 300) String reason, @NotNull @PositiveOrZero Integer version) {
    }

    /** The value in force for the given context and where it came from (scope or the documented default). */
    public record EffectiveSettingResponse(String settingKey, JsonNode value, String source, String scopeType, String scopeRef,
            LocalDate effectiveFrom, String businessRuleId, boolean provisional) {
    }
}
