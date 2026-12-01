package com.tre.identity.security;

import com.tre.identity.entity.AppUser;
import com.tre.identity.repository.AppUserRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/** Loads staff users. Status LOCKED/DISABLED or an active lock window blocks login. */
@Service
public class TreUserDetailsService implements UserDetailsService {

    private final AppUserRepository users;
    private final Clock clock;

    public TreUserDetailsService(AppUserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        String normalized = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        AppUser user = users.findByUsername(normalized).orElseThrow(() -> new UsernameNotFoundException("Bad credentials"));
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        boolean lockedNow = "LOCKED".equals(user.getStatus())
                || (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now));
        return User.withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .disabled("DISABLED".equals(user.getStatus()))
                .accountLocked(lockedNow)
                .authorities(List.of())
                .build();
    }
}
