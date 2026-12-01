package com.tre.identity.security;

import com.tre.identity.repository.AppUserRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

/**
 * After login, users with {@code must_change_password} go to the change-password page first;
 * the original authorization request stays saved and continues after the change.
 */
public class PasswordChangeRequiredHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    public static final String SESSION_FLAG = "tre.mustChangePassword";
    private final AppUserRepository users;

    public PasswordChangeRequiredHandler(AppUserRepository users) {
        this.users = users;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws ServletException, IOException {
        boolean mustChange = users.findByUsername(authentication.getName()).map(u -> u.isMustChangePassword()).orElse(false);
        if (mustChange) {
            request.getSession().setAttribute(SESSION_FLAG, Boolean.TRUE);
            getRedirectStrategy().sendRedirect(request, response, "/password/change");
            return;
        }
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
