package com.tre.identity.security;

import com.tre.commons.time.BusinessClock;
import java.sql.Date;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Computes roles, permissions and location scopes valid today (business date, IST). */
@Service
public class UserClaimsService {

    private final JdbcTemplate jdbc;
    private final BusinessClock clock;

    public UserClaimsService(JdbcTemplate jdbc, BusinessClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public UserClaims forUsername(String username) {
        Date today = Date.valueOf(clock.businessDate());
        List<Object[]> user = jdbc.query("SELECT id, display_name, default_location_id FROM app_user WHERE username=?",
                (rs, i) -> new Object[]{rs.getLong(1), rs.getString(2), (Long) rs.getObject(3, Long.class)}, username);
        if (user.isEmpty()) {
            throw new IllegalArgumentException("Unknown user");
        }
        long userId = (long) user.getFirst()[0];
        Set<String> roles = new LinkedHashSet<>();
        Set<String> locations = new LinkedHashSet<>();
        boolean orgWide = false;
        List<Object[]> grants = jdbc.query("SELECT r.code, urs.location_id FROM user_role_scope urs JOIN role r ON r.id=urs.role_id"
                        + " WHERE urs.user_id=? AND r.active AND urs.valid_from<=? AND (urs.valid_to IS NULL OR urs.valid_to>=?)"
                        + " ORDER BY r.code, urs.location_id",
                (rs, i) -> new Object[]{rs.getString(1), rs.getLong(2)}, userId, today, today);
        for (Object[] g : grants) {
            roles.add((String) g[0]);
            long loc = (long) g[1];
            if (loc == 0L) {
                orgWide = true;
            } else {
                locations.add(String.valueOf(loc));
            }
        }
        List<String> permissions = roles.isEmpty() ? List.of() : jdbc.queryForList(
                "SELECT DISTINCT p.code FROM role_permission rp JOIN permission p ON p.id=rp.permission_id"
                        + " JOIN role r ON r.id=rp.role_id WHERE r.code IN (" + String.join(",", roles.stream().map(r -> "?").toList())
                        + ") ORDER BY p.code", String.class, roles.toArray());
        return new UserClaims(userId, username, (String) user.getFirst()[1], new ArrayList<>(roles), permissions,
                orgWide ? List.of("*") : new ArrayList<>(locations), (Long) user.getFirst()[2]);
    }
}
