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
    record Issue(String email, UUID code, UUID membershipId) {}
    record Receipt(UUID id, Instant expiresAt) {}
    record Joined(UUID fundId, UUID membershipId, String status) {}
    record Ticket(UUID id, UUID fundId, UUID membershipId, UUID acceptedBy, UUID acceptKey,
                  boolean expired, UUID targetMembershipId, String acceptedStatus) {}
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

    record OfflineInput(String displayName) {}
    record Added(UUID id, String displayName, LocalDate joinedOn, String status) {}
    record Member(UUID id, String displayName, LocalDate joinedOn, String status, boolean linked) {}
    static class InvalidName extends RuntimeException {}

    static String name(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isBlank() || value.length() > 100 || value.chars().anyMatch(Character::isISOControl))
            throw new InvalidName();
        return value;
    }

    @Transactional
    public Added add(UUID actor, UUID fund, UUID key, OfflineInput input) {
        requireAdmin(actor, fund);
        String displayName = name(input.displayName());
        db.sql("""
                INSERT INTO memberships(id, fund_id, role, joined_on, status, display_name, offline_creator, offline_key)
                VALUES (?, ?, 'MEMBER', ?, 'CATCH_UP_DUE', ?, ?, ?)
                ON CONFLICT (offline_creator, offline_key) DO NOTHING
                """).params(UUID.randomUUID(), fund, LocalDate.now(clock), displayName, actor, key).update();
        return db.sql("""
                SELECT id, display_name, joined_on, 'CATCH_UP_DUE' AS status FROM memberships
                WHERE offline_creator = ? AND offline_key = ? AND fund_id = ? AND display_name = ?
                """).params(actor, key, fund, displayName).query(Added.class).optional()
                .orElseThrow(Conflict::new);
    }

    @Transactional(readOnly = true)
    public java.util.List<Member> offline(UUID actor, UUID fund) {
        requireAdmin(actor, fund);
        return db.sql("""
                SELECT id, display_name, joined_on, status, user_id IS NOT NULL AS linked
                FROM memberships WHERE fund_id = ? AND offline_creator IS NOT NULL AND ended_on IS NULL
                ORDER BY display_name, id
                """).param(fund).query(Member.class).list();
    }

    private void requireAdmin(UUID actor, UUID fund) {
        var today = LocalDate.now(clock);
        var role = db.sql("""
                SELECT m.role FROM memberships m JOIN funds f ON m.fund_id = f.id
                WHERE m.fund_id = ? AND m.user_id = ? AND f.status IN ('LIVE','SETUP')
                  AND m.active_from <= ? AND (m.ended_on IS NULL OR m.ended_on > ?)
                """).params(fund, actor, today, today).query(String.class).optional()
                .orElseThrow(FundController.Missing::new);
        if (!"ADMIN".equals(role)) throw new Forbidden();
    }

    @Transactional
    public Receipt issue(UUID actor, UUID fund, UUID key, Issue input) {
        requireAdmin(actor, fund);
        UUID target = input.membershipId();
        if (target != null) {
            boolean linked = db.sql("""
                    SELECT user_id IS NOT NULL FROM memberships
                    WHERE id = ? AND fund_id = ? AND offline_creator IS NOT NULL AND ended_on IS NULL
                    FOR UPDATE
                    """).params(target, fund).query(Boolean.class).optional()
                    .orElseThrow(FundController.Missing::new);
            if (linked) throw new Conflict();
        }
        var email = normalize(input.email());
        var code = input.code();
        if (code == null || code.version() != 4 || code.variant() != 2 || code.equals(key)) throw new Invalid();
        UUID id = UUID.randomUUID();
        int inserted = db.sql("""
                INSERT INTO invitations(id, fund_id, issuer_id, issue_key, email_hash, code_hash, target_membership_id)
                VALUES (?, ?, ?, ?, sha256(convert_to(?, 'UTF8')), sha256(convert_to(?, 'UTF8')), CAST(? AS uuid))
                ON CONFLICT DO NOTHING
                """).params(id, fund, actor, key, email, code.toString(), target).update();
        if (target != null && inserted == 1) {
            db.sql("UPDATE memberships SET link_invitation = ? WHERE id = ? AND fund_id = ?")
                    .params(id, target, fund).update();
        }
        return db.sql("""
                SELECT id, expires_at FROM invitations i
                WHERE issuer_id = ? AND issue_key = ? AND fund_id = ?
                  AND email_hash = sha256(convert_to(?, 'UTF8')) AND code_hash = sha256(convert_to(?, 'UTF8'))
                  AND target_membership_id IS NOT DISTINCT FROM CAST(? AS uuid)
                  AND (target_membership_id IS NULL OR EXISTS (
                    SELECT 1 FROM memberships m WHERE m.id = i.target_membership_id AND m.link_invitation = i.id))
                """).params(actor, key, fund, email, code.toString(), target)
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
                SELECT id, fund_id, membership_id, accepted_by, accept_key, expires_at <= now() AS expired,
                       target_membership_id, accepted_status
                FROM invitations WHERE code_hash = sha256(convert_to(?, 'UTF8'))
                  AND email_hash = decode(?, 'hex') FOR UPDATE
                """).params(code.toString(), emailHash).query(Ticket.class).optional()
                .orElseThrow(FundController.Missing::new);
        if (ticket.acceptedBy() != null) {
            if (!actor.equals(ticket.acceptedBy())) throw new FundController.Missing();
            if (!key.equals(ticket.acceptKey())) throw new Conflict();
            return new Joined(ticket.fundId(), ticket.membershipId(),
                    ticket.acceptedStatus() == null ? "CATCH_UP_DUE" : ticket.acceptedStatus());
        }
        if (ticket.expired()) throw new FundController.Missing();
        UUID membership = ticket.targetMembershipId();
        String status = "CATCH_UP_DUE";
        try {
            if (membership == null) {
                membership = UUID.randomUUID();
                db.sql("""
                        INSERT INTO memberships(id, fund_id, user_id, role, active_from, joined_on, status)
                        VALUES (?, ?, ?, 'MEMBER', NULL, ?, 'CATCH_UP_DUE')
                        """).params(membership, ticket.fundId(), actor, LocalDate.now(clock)).update();
            } else {
                // Retain the financial identity and dates. Only the latest code can claim this row.
                status = db.sql("""
                        UPDATE memberships SET user_id = ?
                        WHERE id = ? AND fund_id = ? AND link_invitation = ? AND offline_creator IS NOT NULL
                          AND user_id IS NULL AND ended_on IS NULL
                        RETURNING status
                        """).params(actor, membership, ticket.fundId(), ticket.id())
                        .query(String.class).optional().orElseThrow(Conflict::new);
            }
            db.sql("""
                    UPDATE invitations SET accepted_at = now(), accepted_by = ?, accept_key = ?, membership_id = ?, accepted_status = ?
                    WHERE id = ?
                    """).params(actor, key, membership, status, ticket.id()).update();
        } catch (DuplicateKeyException duplicate) {
            throw new Conflict();
        }
        return new Joined(ticket.fundId(), membership, status);
    }
}
