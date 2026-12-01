package com.tre.commons.outbox;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class EventMapperTest {

    @Test
    void decimalsAreWrittenAsStringsAndIntegersStayNumbers() {
        var mapper = OutboxWriter.eventMapper(JsonMapper.builder().build());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("price", new BigDecimal("2450.00"));
        m.put("qty", new BigDecimal("2.500"));
        m.put("lineNo", 3);
        assertEquals("{\"price\":\"2450.00\",\"qty\":\"2.500\",\"lineNo\":3}", mapper.writeValueAsString(m));
    }
}
