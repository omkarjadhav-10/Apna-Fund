package dev.apna.fund;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.*;

@RestController
class FundController {
    record Summary(UUID id, String name, String role) {}
    record Access(UUID membershipId, String role, String status, String fundStatus,
                  long rosterVersion, List<UUID> effectiveRoster) {}
    record ErrorBody(String code, String message, UUID traceId) {}
    static class Denied extends RuntimeException {}
    static class Missing extends RuntimeException {}

    private final JdbcClient db;
    private final Clock clock;
    private final JwtDecoder decoder;
    private final byte[] serviceBearer;

    FundController(JdbcClient db, Clock clock, JwtDecoder decoder,
                   @Value("${FUND_SERVICE_TOKEN}") String token) {
        if (token.isBlank()) throw new IllegalArgumentException("Missing Financial service credential");
        this.db = db;
        this.clock = clock;
        this.decoder = decoder;
        this.serviceBearer = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    }

    private UUID actor(String token) {
        if (token.isBlank()) throw new Denied();
        String subject = decoder.decode(token).getSubject();
        if (subject == null) throw new Denied();
        return UUID.fromString(subject);
    }

    @GetMapping("/api/v1/funds")
    Map<String, List<Summary>> list(@RequestHeader(value = "Authorization", defaultValue = "") String auth) {
        if (!auth.startsWith("Bearer ")) throw new Denied();
        var funds = db.sql("""
                SELECT f.id, f.name, m.role FROM funds f JOIN memberships m ON m.fund_id = f.id
                WHERE m.user_id = :actor AND f.status = 'LIVE'
                  AND m.active_from <= :today AND (m.ended_on IS NULL OR m.ended_on > :today)
                ORDER BY f.name, f.id
                """).param("actor", actor(auth.substring(7))).param("today", LocalDate.now(clock))
                .query(Summary.class).list();
        return Map.of("items", funds);
    }

    @GetMapping("/internal/v1/funds/{fundId}/access")
    Access access(@PathVariable UUID fundId, @RequestParam UUID actorId, @RequestParam LocalDate on,
                  @RequestHeader(value = "Authorization", defaultValue = "") String auth,
                  @RequestHeader(value = "X-Actor-Token", defaultValue = "") String delegated) {
        if (!MessageDigest.isEqual(serviceBearer, auth.getBytes(StandardCharsets.UTF_8))
                || !actorId.equals(actor(delegated))) throw new Denied();

        // Read the actor and the dated roster from the same PostgreSQL snapshot.
        return db.sql("""
                SELECT m.id, m.role, f.status, f.roster_version,
                       array_agg(r.id ORDER BY r.id) AS roster
                FROM funds f JOIN memberships m ON m.fund_id = f.id
                JOIN memberships r ON r.fund_id = f.id
                WHERE f.id = :fund AND f.status = 'LIVE' AND m.user_id = :actor
                  AND m.active_from <= :today AND (m.ended_on IS NULL OR m.ended_on > :today)
                  AND m.active_from <= :day AND (m.ended_on IS NULL OR m.ended_on > :day)
                  AND r.active_from <= :day AND (r.ended_on IS NULL OR r.ended_on > :day)
                GROUP BY f.id, m.id
                """).param("fund", fundId).param("actor", actorId).param("day", on)
                .param("today", LocalDate.now(clock))
                .query((rs, row) -> new Access(rs.getObject("id", UUID.class), rs.getString("role"),
                        "ACTIVE", rs.getString("status"), rs.getLong("roster_version"),
                        List.of((UUID[]) rs.getArray("roster").getArray())))
                .optional().orElseThrow(Missing::new);
    }

    @ExceptionHandler({Denied.class, JwtException.class, IllegalArgumentException.class})
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    ErrorBody denied() {
        return new ErrorBody("UNAUTHORIZED", "Authentication required.", UUID.randomUUID());
    }

    @ExceptionHandler(Missing.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    ErrorBody missing() {
        return new ErrorBody("NOT_FOUND", "Resource not found.", UUID.randomUUID());
    }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    ErrorBody unavailable() {
        return new ErrorBody("UNAVAILABLE", "Fund access unavailable.", UUID.randomUUID());
    }
}
