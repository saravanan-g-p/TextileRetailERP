package com.tre.identity.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Seeded reference data (V4). Read-only in R1; role editing is an R2 admin feature. */
@Entity
@Table(name = "role")
public class Role {
    @Id
    private Long id;
    private String code;
    private String name;
    private String description;
    @Column(name = "scope_level")
    private String scopeLevel;
    private boolean active;

    protected Role() {
    }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getScopeLevel() { return scopeLevel; }
    public boolean isActive() { return active; }
}
