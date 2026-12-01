package com.tre.identity.service;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.identity.dto.UserDtos.CreateUserRequest;
import com.tre.identity.dto.UserDtos.PermissionResponse;
import com.tre.identity.dto.UserDtos.RoleResponse;
import com.tre.identity.dto.UserDtos.RoleScopeRequest;
import com.tre.identity.dto.UserDtos.RoleScopeResponse;
import com.tre.identity.dto.UserDtos.UpdateUserRequest;
import com.tre.identity.dto.UserDtos.UserResponse;
import com.tre.identity.entity.AppUser;
import com.tre.identity.entity.Role;
import com.tre.identity.entity.UserRoleScope;
import com.tre.identity.repository.AppUserRepository;
import com.tre.identity.repository.RoleRepository;
import com.tre.identity.repository.UserRoleScopeRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAdminService {

    private static final String MANAGE = "hasAuthority('ADMIN_USER_MANAGE')";

    private final AppUserRepository users;
    private final RoleRepository roles;
    private final UserRoleScopeRepository scopes;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final AuditWriter audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public UserAdminService(AppUserRepository users, RoleRepository roles, UserRoleScopeRepository scopes,
            PasswordEncoder encoder, PasswordPolicy policy, AuditWriter audit, JdbcTemplate jdbc, Clock clock) {
        this.users = users;
        this.roles = roles;
        this.scopes = scopes;
        this.encoder = encoder;
        this.policy = policy;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @PreAuthorize(MANAGE)
    @Transactional(readOnly = true)
    public Page<UserResponse> search(String q, String status, Pageable pageable) {
        Map<Long, Role> roleMap = roleMap();
        return users.search(blankToNull(q), blankToNull(status), pageable).map(u -> toResponse(u, roleMap));
    }

    @PreAuthorize(MANAGE)
    @Transactional(readOnly = true)
    public UserResponse get(long id) {
        return toResponse(find(id), roleMap());
    }

    @PreAuthorize(MANAGE)
    @Transactional
    public UserResponse create(CreateUserRequest req) {
        if (users.findByUsername(req.username()).isPresent()) {
            throw BusinessException.conflict("IDN-409-USERNAME", "Username " + req.username() + " already exists.");
        }
        policy.validate(req.temporaryPassword(), req.username(), null);
        AppUser user = new AppUser(req.username(), req.displayName().trim(), encoder.encode(req.temporaryPassword()), CurrentUser.id());
        user.setEmail(blankToNull(req.email()));
        user.setMobile(blankToNull(req.mobile()));
        user.setEmployeeCode(blankToNull(req.employeeCode()));
        user.setDefaultLocationId(req.defaultLocationId());
        user.setMustChangePassword(true);
        users.saveAndFlush(user);
        recordHistory(user);
        replaceScopes(user, req.roleScopes());
        audit.record("USER_CREATED", "app_user", user.getId(), null, null, null,
                Map.of("username", List.of("", user.getUsername()), "roles", List.of("", summary(req.roleScopes()))));
        return toResponse(user, roleMap());
    }

    @PreAuthorize(MANAGE)
    @Transactional
    public UserResponse update(long id, UpdateUserRequest req) {
        AppUser user = find(id);
        if (user.getVersion() != req.version()) {
            throw BusinessException.conflict("GEN-409-STALE", "Someone else changed this user. Reload and try again.");
        }
        if (user.getUsername().equals(CurrentUser.id()) && "DISABLED".equals(req.status())) {
            throw BusinessException.unprocessable("IDN-422-SELF-DISABLE", "You cannot disable your own account.");
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        diff(changes, "displayName", user.getDisplayName(), req.displayName().trim());
        diff(changes, "email", user.getEmail(), blankToNull(req.email()));
        diff(changes, "employeeCode", user.getEmployeeCode(), blankToNull(req.employeeCode()));
        diff(changes, "defaultLocationId", user.getDefaultLocationId(), req.defaultLocationId());
        diff(changes, "status", user.getStatus(), req.status());
        if (!Objects.equals(user.getMobile(), blankToNull(req.mobile()))) {
            changes.put("mobile", List.of("(masked)", "(masked)"));
        }
        user.setDisplayName(req.displayName().trim());
        user.setEmail(blankToNull(req.email()));
        user.setMobile(blankToNull(req.mobile()));
        user.setEmployeeCode(blankToNull(req.employeeCode()));
        user.setDefaultLocationId(req.defaultLocationId());
        user.setStatus(req.status());
        user.setUpdatedBy(CurrentUser.id());
        users.saveAndFlush(user);
        if (!changes.isEmpty()) {
            audit.record("USER_UPDATED", "app_user", user.getId(), null, null, null, changes);
        }
        return toResponse(user, roleMap());
    }

    @PreAuthorize(MANAGE)
    @Transactional
    public UserResponse replaceRoleScopes(long id, List<RoleScopeRequest> requested) {
        AppUser user = find(id);
        String before = currentSummary(user.getId());
        if (user.getUsername().equals(CurrentUser.id())
                && requested.stream().noneMatch(r -> "ADMIN".equals(r.roleCode()))) {
            throw BusinessException.unprocessable("IDN-422-SELF-ADMIN", "You cannot remove your own ADMIN role.");
        }
        scopes.deleteAll(scopes.findByUserIdOrderByIdAsc(user.getId()));
        scopes.flush();
        replaceScopes(user, requested);
        audit.record("USER_ROLES_CHANGED", "app_user", user.getId(), null, null, null,
                Map.of("roles", List.of(before, summary(requested))));
        return toResponse(user, roleMap());
    }

    @PreAuthorize(MANAGE)
    @Transactional
    public void resetPassword(long id, String temporaryPassword) {
        AppUser user = find(id);
        policy.validate(temporaryPassword, user.getUsername(), user.getId());
        user.setPasswordHash(encoder.encode(temporaryPassword));
        user.setMustChangePassword(true);
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setPasswordChangedAt(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        user.setUpdatedBy(CurrentUser.id());
        users.saveAndFlush(user);
        recordHistory(user);
        audit.record("USER_PASSWORD_RESET", "app_user", user.getId(), null);
    }

    @PreAuthorize(MANAGE)
    @Transactional
    public void unlock(long id) {
        AppUser user = find(id);
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        if ("LOCKED".equals(user.getStatus())) {
            user.setStatus("ACTIVE");
        }
        user.setUpdatedBy(CurrentUser.id());
        audit.record("USER_UNLOCKED", "app_user", user.getId(), null);
    }

    /** Self-service change from the login flow; the user proved the current password. */
    @Transactional
    public void changeOwnPassword(String username, String currentPassword, String newPassword) {
        AppUser user = users.findByUsername(username).orElseThrow();
        if (!encoder.matches(currentPassword, user.getPasswordHash())) {
            throw BusinessException.unprocessable("IDN-422-PASSWORD-CURRENT", "Current password is not correct.");
        }
        if (encoder.matches(newPassword, user.getPasswordHash())) {
            throw BusinessException.unprocessable("IDN-422-PASSWORD-REUSED", "Choose a password different from the current one.");
        }
        policy.validate(newPassword, user.getUsername(), user.getId());
        user.setPasswordHash(encoder.encode(newPassword));
        user.setMustChangePassword(false);
        user.setPasswordChangedAt(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        user.setUpdatedBy(username);
        users.saveAndFlush(user);
        recordHistory(user);
        jdbc.update("INSERT INTO audit_log (actor_type, actor_id, action, entity_type, entity_id) VALUES ('USER',?,?,?,?)",
                username, "USER_PASSWORD_CHANGED", "app_user", String.valueOf(user.getId()));
    }

    @PreAuthorize(MANAGE)
    @Transactional(readOnly = true)
    public List<RoleResponse> roles() {
        Map<String, List<String>> perms = jdbc.query("SELECT r.code, p.code FROM role_permission rp JOIN role r ON r.id=rp.role_id"
                        + " JOIN permission p ON p.id=rp.permission_id ORDER BY r.code, p.code",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2)})
                .stream().collect(Collectors.groupingBy(a -> a[0], LinkedHashMap::new,
                        Collectors.mapping(a -> a[1], Collectors.toList())));
        return roles.findAll().stream().filter(Role::isActive)
                .map(r -> new RoleResponse(r.getId(), r.getCode(), r.getName(), r.getDescription(), r.getScopeLevel(),
                        perms.getOrDefault(r.getCode(), List.of())))
                .toList();
    }

    @PreAuthorize(MANAGE)
    @Transactional(readOnly = true)
    public List<PermissionResponse> permissions() {
        return jdbc.query("SELECT code, module, description FROM permission ORDER BY module, code",
                (rs, i) -> new PermissionResponse(rs.getString(1), rs.getString(2), rs.getString(3)));
    }

    private void replaceScopes(AppUser user, List<RoleScopeRequest> requested) {
        Map<String, Role> byCode = roles.findAll().stream().collect(Collectors.toMap(Role::getCode, Function.identity()));
        for (RoleScopeRequest r : requested) {
            Role role = byCode.get(r.roleCode());
            if (role == null || !role.isActive()) {
                throw BusinessException.unprocessable("IDN-422-ROLE", "Unknown role " + r.roleCode() + ".");
            }
            boolean orgRole = "ORG".equals(role.getScopeLevel());
            if (orgRole && r.locationId() != null) {
                throw BusinessException.unprocessable("IDN-422-ROLE-SCOPE", "Role " + role.getCode() + " is organization-wide; do not give a location.");
            }
            if (!orgRole && r.locationId() == null) {
                throw BusinessException.unprocessable("IDN-422-ROLE-SCOPE", "Role " + role.getCode() + " needs a location.");
            }
            if (r.validTo() != null && r.validTo().isBefore(r.validFrom())) {
                throw BusinessException.unprocessable("IDN-422-ROLE-DATES", "Valid-to date is before valid-from for " + role.getCode() + ".");
            }
            scopes.save(new UserRoleScope(user.getId(), role.getId(), r.locationId(), r.validFrom(), r.validTo(), CurrentUser.id()));
        }
        scopes.flush();
    }

    private void recordHistory(AppUser user) {
        jdbc.update("INSERT INTO password_history (user_id, password_hash) VALUES (?,?)", user.getId(), user.getPasswordHash());
    }

    private UserResponse toResponse(AppUser u, Map<Long, Role> roleMap) {
        List<RoleScopeResponse> rs = scopes.findByUserIdOrderByIdAsc(u.getId()).stream()
                .map(s -> {
                    Role role = roleMap.get(s.getRoleId());
                    return new RoleScopeResponse(s.getId(), role.getCode(), role.getName(), s.getScopeType(),
                            s.getLocationId() == 0L ? null : s.getLocationId(), s.getValidFrom(), s.getValidTo());
                }).toList();
        boolean locked = "LOCKED".equals(u.getStatus()) || (u.getLockedUntil() != null
                && u.getLockedUntil().isAfter(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
        return new UserResponse(u.getId(), u.getUsername(), u.getDisplayName(), u.getEmail(), maskMobile(u.getMobile()),
                u.getEmployeeCode(), u.getStatus(), u.isMustChangePassword(), locked, u.getLastLoginAt(),
                u.getDefaultLocationId(), u.getVersion(), rs);
    }

    /** Architecture 05 section 7: mobile numbers are shown masked, e.g. 98******21. */
    static String maskMobile(String mobile) {
        if (mobile == null || mobile.length() < 6) {
            return mobile == null ? null : "******";
        }
        return mobile.substring(0, 2) + "*".repeat(mobile.length() - 4) + mobile.substring(mobile.length() - 2);
    }

    private String currentSummary(Long userId) {
        Map<Long, Role> roleMap = roleMap();
        return scopes.findByUserIdOrderByIdAsc(userId).stream()
                .map(s -> roleMap.get(s.getRoleId()).getCode() + "@" + (s.getLocationId() == 0L ? "ORG" : s.getLocationId()))
                .collect(Collectors.joining(","));
    }

    private static String summary(List<RoleScopeRequest> scopes) {
        return scopes.stream().map(s -> s.roleCode() + "@" + (s.locationId() == null ? "ORG" : s.locationId()))
                .collect(Collectors.joining(","));
    }

    private Map<Long, Role> roleMap() {
        return roles.findAll().stream().collect(Collectors.toMap(Role::getId, Function.identity()));
    }

    private AppUser find(long id) {
        return users.findById(id).orElseThrow(() -> BusinessException.notFound("IDN-404-USER", "User " + id + " not found."));
    }

    private static void diff(Map<String, Object> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            changes.put(field, java.util.Arrays.asList(before, after));
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
