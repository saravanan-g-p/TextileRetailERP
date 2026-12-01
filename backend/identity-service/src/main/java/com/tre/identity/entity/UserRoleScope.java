package com.tre.identity.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;

/** A role granted to a user, organization-wide (location 0) or for one location. */
@Entity
@Table(name = "user_role_scope")
public class UserRoleScope {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "role_id", nullable = false)
    private Long roleId;
    @Column(name = "scope_type", nullable = false)
    private String scopeType;
    @Column(name = "location_id", nullable = false)
    private Long locationId;
    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;
    @Column(name = "valid_to")
    private LocalDate validTo;
    @Column(name = "created_by", nullable = false)
    private String createdBy;

    protected UserRoleScope() {
    }

    public UserRoleScope(Long userId, Long roleId, Long locationId, LocalDate validFrom, LocalDate validTo, String createdBy) {
        this.userId = userId;
        this.roleId = roleId;
        this.locationId = locationId == null ? 0L : locationId;
        this.scopeType = this.locationId == 0L ? "ORG" : "LOCATION";
        this.validFrom = validFrom;
        this.validTo = validTo;
        this.createdBy = createdBy;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public Long getRoleId() { return roleId; }
    public String getScopeType() { return scopeType; }
    public Long getLocationId() { return locationId; }
    public LocalDate getValidFrom() { return validFrom; }
    public LocalDate getValidTo() { return validTo; }
    public void setValidTo(LocalDate validTo) { this.validTo = validTo; }
}
