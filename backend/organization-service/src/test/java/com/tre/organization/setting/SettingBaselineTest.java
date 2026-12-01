package com.tre.organization.setting;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SettingBaselineTest {

    private final ObjectMapper mapper = JsonMapper.builder().build();

    private SettingDefinition def(String type, String scopes, String json) {
        return new SettingDefinition(1, "k", type, SettingDefinition.scopes(scopes), mapper.readTree(json), null, null, null,
                "BR-X", "d", "svc", true, false);
    }

    @Test
    void scalarDefaultIsOrgWide() {
        List<SettingService.Baseline> b = SettingService.baselines(def("INTEGER", "ORG", "20"));
        assertEquals(1, b.size());
        assertEquals("ORG", b.getFirst().scopeType());
        assertEquals("*", b.getFirst().scopeRef());
        assertEquals(20, b.getFirst().value().asInt());
    }

    @Test
    void perRoleDefaultExpandsToRoleScope() {
        List<SettingService.Baseline> b = SettingService.baselines(
                def("DECIMAL", "ROLE,CATEGORY", "{\"CASHIER\":5,\"FLOOR_SUPERVISOR\":15,\"BRANCH_MANAGER\":30}"));
        assertEquals(3, b.size());
        assertEquals("ROLE", b.getFirst().scopeType());
        assertEquals("CASHIER", b.getFirst().scopeRef());
        assertEquals(5, b.getFirst().value().asInt());
    }

    @Test
    void stringDefaultForGapPolicy() {
        List<SettingService.Baseline> b = SettingService.baselines(def("STRING", "ORG", "\"HIGHER_RATE\""));
        assertEquals("HIGHER_RATE", b.getFirst().value().asString());
    }
}
