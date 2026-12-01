package com.tre.identity.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Request and response bodies for user administration. Server-owned fields (id, status history, hash) are never accepted. */
public final class UserDtos {

    private UserDtos() {
    }

    public record RoleScopeRequest(
            @NotBlank @Size(max = 40) String roleCode,
            @Positive Long locationId,
            @NotNull LocalDate validFrom,
            LocalDate validTo) {
    }

    public record CreateUserRequest(
            @NotBlank @Pattern(regexp = "^[a-z0-9._-]{3,60}$", message = "lower-case letters, digits, dot, dash or underscore, 3-60 characters") String username,
            @NotBlank @Size(max = 120) String displayName,
            @Email @Size(max = 160) String email,
            @Pattern(regexp = "^[0-9+]{10,15}$", message = "10-15 digits") String mobile,
            @Size(max = 30) String employeeCode,
            @Positive Long defaultLocationId,
            @NotBlank @Size(max = 128) String temporaryPassword,
            @NotNull @Size(min = 1, max = 50) List<@Valid RoleScopeRequest> roleScopes) {
    }

    public record UpdateUserRequest(
            @NotBlank @Size(max = 120) String displayName,
            @Email @Size(max = 160) String email,
            @Pattern(regexp = "^[0-9+]{10,15}$", message = "10-15 digits") String mobile,
            @Size(max = 30) String employeeCode,
            @Positive Long defaultLocationId,
            @NotBlank @Pattern(regexp = "ACTIVE|DISABLED") String status,
            @NotNull Integer version) {
    }

    public record ReplaceRoleScopesRequest(@NotNull @Size(max = 50) List<@Valid RoleScopeRequest> roleScopes) {
    }

    public record ResetPasswordRequest(@NotBlank @Size(max = 128) String temporaryPassword) {
    }

    public record RoleScopeResponse(Long id, String roleCode, String roleName, String scopeType, Long locationId,
            LocalDate validFrom, LocalDate validTo) {
    }

    public record UserResponse(Long id, String username, String displayName, String email, String mobileMasked,
            String employeeCode, String status, boolean mustChangePassword, boolean locked, LocalDateTime lastLoginAt,
            Long defaultLocationId, int version, List<RoleScopeResponse> roleScopes) {
    }

    public record RoleResponse(Long id, String code, String name, String description, String scopeLevel,
            List<String> permissions) {
    }

    public record PermissionResponse(String code, String module, String description) {
    }
}
