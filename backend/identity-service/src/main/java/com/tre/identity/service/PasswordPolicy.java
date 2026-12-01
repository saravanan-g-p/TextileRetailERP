package com.tre.identity.service;

import com.tre.commons.error.BusinessException;
import com.tre.identity.config.IdentityProperties;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** BR-SEC-03: minimum length, at least one letter and one digit, not the username, not one of the last N. */
@Component
public class PasswordPolicy {

    private final IdentityProperties properties;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;

    public PasswordPolicy(IdentityProperties properties, PasswordEncoder encoder, JdbcTemplate jdbc) {
        this.properties = properties;
        this.encoder = encoder;
        this.jdbc = jdbc;
    }

    public void validate(String raw, String username, Long userId) {
        int min = properties.password().minLength();
        if (raw == null || raw.length() < min) {
            throw BusinessException.unprocessable("IDN-422-PASSWORD-SHORT", "Password must have at least " + min + " characters.");
        }
        if (raw.length() > 128) {
            throw BusinessException.unprocessable("IDN-422-PASSWORD-LONG", "Password must have at most 128 characters.");
        }
        if (raw.chars().noneMatch(Character::isLetter) || raw.chars().noneMatch(Character::isDigit)) {
            throw BusinessException.unprocessable("IDN-422-PASSWORD-WEAK", "Password must contain letters and digits.");
        }
        if (username != null && raw.toLowerCase(Locale.ROOT).contains(username.toLowerCase(Locale.ROOT))) {
            throw BusinessException.unprocessable("IDN-422-PASSWORD-USERNAME", "Password must not contain the username.");
        }
        if (userId != null) {
            List<String> recent = jdbc.queryForList("SELECT password_hash FROM password_history WHERE user_id=?"
                    + " ORDER BY created_at DESC, id DESC LIMIT ?", String.class, userId, properties.password().historyCount());
            for (String hash : recent) {
                if (encoder.matches(raw, hash)) {
                    throw BusinessException.unprocessable("IDN-422-PASSWORD-REUSED",
                            "Password was used recently. Choose a different one.");
                }
            }
        }
    }
}
