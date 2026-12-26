package dev.apna.fund;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Invitations {
    record Issue(String email, UUID code) {}
    record Receipt(UUID id, Instant expiresAt) {}
    record Joined(UUID fundId, UUID membershipId, String status) {}
    record Ticket(UUID id, UUID fundId, UUID membershipId, UUID acceptedBy, UUID acceptKey,
                  boolean expired) {}
    static class Invalid extends RuntimeException {}
    static class Forbidden extends RuntimeException {}
    static class Conflict extends RuntimeException {}
    static class Limited extends RuntimeException {}

    private final JdbcClient db;
    private final Clock clock;

    Invitations(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    static String normalize(String value) {
        if (value == null) throw new Invalid();
        String email = value.strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !email.matches("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9-]+(\\.[a-z0-9-]+)+"))
            throw new Invalid();
        return email;
    }

    @Transactional
    public Receipt issue(UUID actor, UUID fund, UUID key, Issue input) {
        var today = LocalDate.now(clock);
        var role = db.sql("""
                SELECT m.role FROM memberships m JOIN funds f ON m.fund_id = f.id
                WHERE m.fund_id = ? AND m.user_id = ? AND f.status IN ('LIVE','SETUP')
                  AND m.active_from <= ? AND (m.ended_on IS NULL OR m.ended_on > ?)
                """).params(fund, actor, today, today).query(String.class).optional()
                .orElseThrow(FundController.Missing::new);
        if (!"ADMIN".equals(role)) throw new Forbidden();
        var email = normalize(input.email());
        var code = input.code();
        if (code == null || code.version() != 4 || code.variant() != 2 || code.equals(key)) throw new Invalid();
        db.sql("""
                INSERT INTO invitations(id, fund_id, issuer_id, issue_key, email_hash, code_hash)
                VALUES (?, ?, ?, ?, sha256(convert_to(?, 'UTF8')), sha256(convert_to(?, 'UTF8')))
                ON CONFLICT DO NOTHING
                """).params(UUID.randomUUID(), fund, actor, key, email, code.toString()).update();
        return db.sql("""
                SELECT id, expires_at FROM invitations
                WHERE issuer_id = ? AND issue_key = ? AND fund_id = ?
                  AND email_hash = sha256(convert_to(?, 'UTF8')) AND code_hash = sha256(convert_to(?, 'UTF8'))
                """).params(actor, key, fund, email, code.toString())
                .query((rs, row) -> new Receipt(rs.getObject("id", UUID.class), rs.getTimestamp("expires_at").toInstant()))
                .optional().orElseThrow(Conflict::new);
    }

    // Commit attempts separately so a rejected code still consumes its allowance.
    public void countAttempt(UUID actor) {
        int changed = db.sql("""
                INSERT INTO invitation_limits(actor_id, window_start, attempts) VALUES (?, now(), 1)
                ON CONFLICT (actor_id) DO UPDATE SET
                  window_start = CASE WHEN invitation_limits.window_start <= now() - interval '1 minute'
                    THEN now() ELSE invitation_limits.window_start END,
                  attempts = CASE WHEN invitation_limits.window_start <= now() - interval '1 minute'
                    THEN 1 ELSE invitation_limits.attempts + 1 END
                WHERE invitation_limits.attempts < 10 OR invitation_limits.window_start <= now() - interval '1 minute'
                """).param(actor).update();
        if (changed == 0) throw new Limited();
    }

    @Transactional
    public Joined accept(UUID actor, String emailHash, UUID code, UUID key) {
        var ticket = db.sql("""
                SELECT id, fund_id, membership_id, accepted_by, accept_key, expires_at <= now() AS expired
                FROM invitations WHERE code_hash = sha256(convert_to(?, 'UTF8'))
                  AND email_hash = decode(?, 'hex') FOR UPDATE
                """).params(code.toString(), emailHash).query(Ticket.class).optional()
                .orElseThrow(FundController.Missing::new);
        if (ticket.acceptedBy() != null) {
            if (!actor.equals(ticket.acceptedBy())) throw new FundController.Missing();
            if (!key.equals(ticket.acceptKey())) throw new Conflict();
            return new Joined(ticket.fundId(), ticket.membershipId(), "CATCH_UP_DUE");
        }
        if (ticket.expired()) throw new FundController.Missing();
        UUID membership = UUID.randomUUID();
        try {
            db.sql("""
                    INSERT INTO memberships(id, fund_id, user_id, role, active_from, joined_on, status)
                    VALUES (?, ?, ?, 'MEMBER', NULL, ?, 'CATCH_UP_DUE')
                    """).params(membership, ticket.fundId(), actor, LocalDate.now(clock)).update();
            db.sql("""
                    UPDATE invitations SET accepted_at = now(), accepted_by = ?, accept_key = ?, membership_id = ?
                    WHERE id = ?
                    """).params(actor, key, membership, ticket.id()).update();
        } catch (DuplicateKeyException duplicate) {
            throw new Conflict();
        }
        return new Joined(ticket.fundId(), membership, "CATCH_UP_DUE");
    }
}
