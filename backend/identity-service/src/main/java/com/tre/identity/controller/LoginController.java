package com.tre.identity.controller;

import com.tre.commons.error.BusinessException;
import com.tre.identity.security.PasswordChangeRequiredHandler;
import com.tre.identity.service.UserAdminService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.Principal;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Server-rendered login and change-password pages (Thymeleaf, light theme, brand #0014D1). */
@Controller
class LoginController {

    private final UserAdminService users;
    private final HttpSessionRequestCache requestCache = new HttpSessionRequestCache();

    LoginController(UserAdminService users) {
        this.users = users;
    }

    @GetMapping("/login")
    String login() {
        return "login";
    }

    @GetMapping("/")
    String home() {
        return "signed-in";
    }

    @GetMapping("/password/change")
    String changeForm() {
        return "change-password";
    }

    @PostMapping("/password/change")
    String change(@RequestParam String currentPassword, @RequestParam String newPassword,
            @RequestParam String confirmPassword, Principal principal, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        if (!newPassword.equals(confirmPassword)) {
            model.addAttribute("error", "The new passwords do not match.");
            return "change-password";
        }
        try {
            users.changeOwnPassword(principal.getName(), currentPassword, newPassword);
        } catch (BusinessException e) {
            model.addAttribute("error", e.getMessage());
            return "change-password";
        }
        request.getSession().removeAttribute(PasswordChangeRequiredHandler.SESSION_FLAG);
        SavedRequest saved = requestCache.getRequest(request, response);
        return "redirect:" + (saved != null ? saved.getRedirectUrl() : "/");
    }
}
