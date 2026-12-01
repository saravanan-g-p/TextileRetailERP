package com.tre.commons.feign;

import com.tre.commons.web.CorrelationId;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Propagates the caller's access token and the correlation id on service-to-service calls made
 * on behalf of a user (architecture 05 section 2).
 */
public class TokenRelayRequestInterceptor implements RequestInterceptor {

    @Override
    public void apply(RequestTemplate template) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwt && !template.headers().containsKey("Authorization")) {
            template.header("Authorization", "Bearer " + jwt.getToken().getTokenValue());
        }
        template.header(CorrelationId.HEADER, CorrelationId.current());
    }
}
