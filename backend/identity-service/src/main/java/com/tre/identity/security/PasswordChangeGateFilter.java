package com.tre.identity.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/** While a password change is pending, the session can only reach the change page, static files and logout. */
public class PasswordChangeGateFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (session != null && Boolean.TRUE.equals(session.getAttribute(PasswordChangeRequiredHandler.SESSION_FLAG))
                && !path.startsWith("/password/change") && !path.startsWith("/css/") && !path.equals("/logout")
                && !path.startsWith("/actuator/health")) {
            response.sendRedirect(request.getContextPath() + "/password/change");
            return;
        }
        chain.doFilter(request, response);
    }
}
