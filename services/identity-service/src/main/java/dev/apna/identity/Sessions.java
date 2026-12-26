package dev.apna.identity;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Sessions {
    record Tokens(String accessToken, String refreshToken) {}

    private final JdbcClient db;
    private final Clock clock;
    private final JwtEncoder encoder;
    private final SecureRandom random = new SecureRandom();

    Sessions(JdbcClient db, Clock clock, JwtEncoder encoder) {
        this.db = db;
        this.clock = clock;
        this.encoder = encoder;
    }

    @Transactional
    public Tokens signIn(Subjects.Subject subject) {
        UUID id = db.sql("""
                INSERT INTO users (id, google_sub, display_name, email) VALUES (?, ?, ?, ?)
                ON CONFLICT (google_sub) DO UPDATE SET email = excluded.email, display_name = excluded.display_name
                RETURNING id
                """).params(subject.initialId(), subject.googleSub(), subject.name(), subject.email())
                .query(UUID.class).single();
        return issue(id);
    }

    @Transactional
    public Tokens rotate(String token) {
        UUID id = db.sql("""
                UPDATE sessions SET revoked_at = now()
                WHERE refresh_hash = sha256(convert_to(?, 'UTF8'))
                  AND revoked_at IS NULL AND expires_at > now()
                RETURNING user_id
                """).param(token).query(UUID.class).optional()
                .orElseThrow(Subjects.InvalidCredential::new);
        return issue(id);
    }

    public void logout(String token) {
        db.sql("""
                UPDATE sessions SET revoked_at = now()
                WHERE refresh_hash = sha256(convert_to(?, 'UTF8')) AND revoked_at IS NULL
                """).param(token).update();
    }

    private Tokens issue(UUID id) {
        var now = clock.instant();
        String emailHash = db.sql("""
                SELECT encode(sha256(convert_to(lower(trim(email)), 'UTF8')), 'hex') FROM users WHERE id = ?
                """).param(id).query(String.class).single();
        var claims = JwtClaimsSet.builder().issuer("apna-identity").audience(List.of("apna-api"))
                .claim("inviteEmailHash", emailHash)
                .subject(id.toString()).issuedAt(now).expiresAt(now.plus(Duration.ofMinutes(10)))
                .id(UUID.randomUUID().toString()).build();
        var access = encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.sql("""
                INSERT INTO sessions (user_id, refresh_hash, expires_at)
                VALUES (?, sha256(convert_to(?, 'UTF8')), ?)
                """).params(id, refresh, Timestamp.from(now.plus(Duration.ofDays(30)))).update();
        return new Tokens(access, refresh);
    }
}
