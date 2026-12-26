package dev.apna.identity;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@RestController
record ProfileController(JdbcClient db, JwtDecoder decoder) {
    record Profile(UUID id, String name, String email) {}

    @GetMapping("/api/v1/me")
    Profile me(@RequestHeader(value = "Authorization", defaultValue = "") String bearer) {
        if (!bearer.startsWith("Bearer ")) throw new ResponseStatusException(UNAUTHORIZED);
        UUID actor;
        try {
            var jwt = decoder.decode(bearer.substring(7));
            if (jwt.getSubject() == null || jwt.getExpiresAt() == null) throw new ResponseStatusException(UNAUTHORIZED);
            actor = UUID.fromString(jwt.getSubject());
        } catch (JwtException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        return db.sql("SELECT id, display_name AS name, email FROM users WHERE id = ?")
                .param(actor).query(Profile.class).optional()
                .orElseThrow(() -> new ResponseStatusException(UNAUTHORIZED));
    }
}
