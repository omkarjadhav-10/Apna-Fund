package dev.apna.fund;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FundSetup {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Summary(UUID id, String name, String role, @JsonRawValue String setup, String status) {}
    static class Conflict extends RuntimeException {}

    private final JdbcClient db;
    private final Clock clock;

    FundSetup(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    List<Summary> list(UUID actor, boolean includeSetup) {
        return db.sql("""
                SELECT f.id, f.name, m.role,
                       CASE WHEN f.status = 'SETUP' THEN s.payload::text END AS setup,
                       CASE WHEN m.status = 'CATCH_UP_DUE' THEN m.status END AS status
                FROM funds f JOIN memberships m ON m.fund_id = f.id
                LEFT JOIN setup_requests s ON s.fund_id = f.id AND s.actor_id = m.user_id
                WHERE m.user_id = :actor
                  AND (m.ended_on IS NULL OR m.ended_on > :today)
                  AND ((:includeSetup AND m.status = 'CATCH_UP_DUE')
                       OR (m.active_from <= :today AND (f.status = 'LIVE'
                           OR (:includeSetup AND f.status = 'SETUP'
                               AND m.role = 'ADMIN' AND s.fund_id IS NOT NULL))))
                ORDER BY f.name, f.id
                """).param("actor", actor).param("today", LocalDate.now(clock))
                .param("includeSetup", includeSetup).query(Summary.class).list();
    }

    @Transactional
    public Summary create(UUID actor, UUID key, JsonNode input) {
        var today = LocalDate.now(clock);
        SetupInput.validate(input, today);
        UUID fund = UUID.randomUUID();
        String payload = input.toString();
        int inserted = db.sql("""
                INSERT INTO setup_requests(actor_id, request_key, fund_id, payload)
                VALUES (?, ?, ?, CAST(? AS jsonb))
                ON CONFLICT (actor_id, request_key) DO NOTHING
                """).params(actor, key, fund, payload).update();
        if (inserted == 0) {
            // Use a new statement snapshot after the concurrent writer commits.
            fund = db.sql("""
                    SELECT s.fund_id, s.payload = CAST(? AS jsonb) AS identical
                    FROM setup_requests s JOIN memberships m ON m.fund_id = s.fund_id
                    WHERE s.actor_id = ? AND s.request_key = ? AND m.user_id = s.actor_id
                      AND m.role = 'ADMIN' AND m.active_from <= ? AND (m.ended_on IS NULL OR m.ended_on > ?)
                    """).params(payload, actor, key, today, today).query((rs, row) -> {
                        if (!rs.getBoolean("identical")) throw new Conflict();
                        return rs.getObject("fund_id", UUID.class);
                    }).optional().orElseThrow(FundController.Missing::new);
        } else {
            db.sql("INSERT INTO funds(id, name, status, roster_version) VALUES (?, ?, 'SETUP', 1)")
                    .params(fund, input.get("name").textValue().strip()).update();
            db.sql("""
                    INSERT INTO memberships(id, fund_id, user_id, role, active_from)
                    VALUES (?, ?, ?, 'ADMIN', ?)
                    """).params(UUID.randomUUID(), fund, actor, today).update();
        }
        return new Summary(fund, input.get("name").textValue().strip(), "ADMIN", payload, null);
    }
}
