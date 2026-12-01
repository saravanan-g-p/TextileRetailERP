package com.tre.organization.setting;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record SettingDefinition(long id, String settingKey, String dataType, List<String> allowedScopes, JsonNode defaultValue,
        BigDecimal minValue, BigDecimal maxValue, List<String> allowedValues, String businessRuleId, String description,
        String owningService, boolean requiresApproval, boolean provisional) {

    static List<String> scopes(String csv) {
        return Arrays.stream(csv.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
