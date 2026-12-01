package com.tre.commons.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** {@code perms} claim -> authorities (e.g. PURCHASE_PO_APPROVE); {@code roles} -> ROLE_x; {@code scope} -> SCOPE_x. */
public class TreJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Collection<GrantedAuthority> authorities = new ArrayList<>();
        for (String p : list(jwt, TreClaims.PERMISSIONS)) {
            authorities.add(new SimpleGrantedAuthority(p));
        }
        for (String r : list(jwt, TreClaims.ROLES)) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + r));
        }
        Object scope = jwt.getClaims().get("scope");
        if (scope instanceof String s && !s.isBlank()) {
            for (String sc : s.split(" ")) {
                authorities.add(new SimpleGrantedAuthority("SCOPE_" + sc));
            }
        } else if (scope instanceof Collection<?> c) {
            c.forEach(sc -> authorities.add(new SimpleGrantedAuthority("SCOPE_" + sc)));
        }
        return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
    }

    static List<String> list(Jwt jwt, String claim) {
        Object value = jwt.getClaims().get(claim);
        if (value instanceof Collection<?> c) {
            return c.stream().map(String::valueOf).toList();
        }
        if (value instanceof String s && !s.isBlank()) {
            return List.of(s.split(","));
        }
        return List.of();
    }
}
