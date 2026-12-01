package com.tre.commons.error;

import java.util.Map;

/**
 * Maps database constraint names (named by convention, see database-design/01-conventions.md)
 * to user-facing problem codes. Each service registers its own entries as a bean; unknown
 * constraints map to a generic conflict without leaking SQL.
 */
public record ConstraintMessages(Map<String, Entry> entries) {

    public record Entry(String code, String message) {
    }

    public static ConstraintMessages of(Map<String, Entry> entries) {
        return new ConstraintMessages(Map.copyOf(entries));
    }

    public Entry find(String rawMessage) {
        if (rawMessage == null) {
            return null;
        }
        String lower = rawMessage.toLowerCase(java.util.Locale.ROOT);
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if (lower.contains(e.getKey().toLowerCase(java.util.Locale.ROOT))) {
                return e.getValue();
            }
        }
        return null;
    }
}
