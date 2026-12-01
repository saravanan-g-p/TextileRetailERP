package com.tre.identity.controller;

import com.tre.commons.api.PageRequests;
import com.tre.commons.api.PageResponse;
import com.tre.commons.api.SpringDataPages;
import com.tre.identity.dto.UserDtos.CreateUserRequest;
import com.tre.identity.dto.UserDtos.PermissionResponse;
import com.tre.identity.dto.UserDtos.ReplaceRoleScopesRequest;
import com.tre.identity.dto.UserDtos.ResetPasswordRequest;
import com.tre.identity.dto.UserDtos.RoleResponse;
import com.tre.identity.dto.UserDtos.UpdateUserRequest;
import com.tre.identity.dto.UserDtos.UserResponse;
import com.tre.identity.service.UserAdminService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
class UserAdminController {

    private final UserAdminService service;

    UserAdminController(UserAdminService service) {
        this.service = service;
    }

    @GetMapping("/users")
    PageResponse<UserResponse> list(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        var result = service.search(q, status, PageRequests.of(page, size, Sort.by("username")));
        return SpringDataPages.toResponse(result, u -> u);
    }

    @GetMapping("/users/{id}")
    UserResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    UserResponse create(@Valid @RequestBody CreateUserRequest request) {
        return service.create(request);
    }

    @PutMapping("/users/{id}")
    UserResponse update(@PathVariable long id, @Valid @RequestBody UpdateUserRequest request) {
        return service.update(id, request);
    }

    @PutMapping("/users/{id}/role-scopes")
    UserResponse replaceRoles(@PathVariable long id, @Valid @RequestBody ReplaceRoleScopesRequest request) {
        return service.replaceRoleScopes(id, request.roleScopes());
    }

    @PostMapping("/users/{id}/password-reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@PathVariable long id, @Valid @RequestBody ResetPasswordRequest request) {
        service.resetPassword(id, request.temporaryPassword());
    }

    @PostMapping("/users/{id}/unlock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlock(@PathVariable long id) {
        service.unlock(id);
    }

    @GetMapping("/roles")
    List<RoleResponse> roles() {
        return service.roles();
    }

    @GetMapping("/permissions")
    List<PermissionResponse> permissions() {
        return service.permissions();
    }
}
