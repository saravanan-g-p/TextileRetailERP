package com.tre.organization.master;

public record ReasonCode(long id, String reasonGroup, String code, String description, boolean requiresText, boolean active) {
}
