package com.tre.gateway;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * {@code GET /api/session/me}: who is logged in, for the shell's SessionService
 * (frontend-federation section 4). Values come from the ID token issued by identity-service.
 * Declared as a router function with the highest order so the catch-all frontend route never
 * shadows it. Reading the CsrfToken makes sure the XSRF-TOKEN cookie exists before the first POST.
 */
@Configuration(proxyBeanMethods = false)
class SessionController {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    RouterFunction<ServerResponse> sessionMeRoute() {
        return RouterFunctions.route().GET("/api/session/me", request -> {
            if (!(request.principal().orElse(null) instanceof OAuth2AuthenticationToken token)
                    || !(token.getPrincipal() instanceof OidcUser user)) {
                return ServerResponse.status(HttpStatus.UNAUTHORIZED).build();
            }
            if (request.attribute(CsrfToken.class.getName()).orElse(null) instanceof CsrfToken csrf) {
                csrf.getToken();
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", user.getClaimAsString("uid"));
            body.put("username", user.getSubject());
            body.put("displayName", user.getClaimAsString("name"));
            body.put("roles", list(user.getClaim("roles")));
            body.put("permissions", list(user.getClaim("perms")));
            body.put("locations", list(user.getClaim("loc")));
            String defLoc = user.getClaimAsString("def_loc");
            body.put("defaultLocationId", defLoc == null || "null".equals(defLoc) ? null : Long.valueOf(defLoc));
            return ServerResponse.ok().header("Cache-Control", "no-store").body(body);
        }).build();
    }

    private static List<String> list(Object value) {
        if (value instanceof List<?> l) {
            return l.stream().map(String::valueOf).toList();
        }
        return List.of();
    }
}
