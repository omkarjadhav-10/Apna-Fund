package dev.apna.financial;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Submissions {
    record Result(UUID id, String status, String amountPaise) {}

    private final JdbcTemplate db;

    Submissions(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional
    public Result record(UUID fund, UUID actor, FundAccess.Snapshot payer, UUID key,
                         long paise, String reference, LocalDate paidOn) {
        if (db.queryForList("SELECT id FROM fund_accounts WHERE fund_id=? FOR UPDATE",
                            UUID.class, fund).isEmpty()) throw Problem.missing();

        // Canonical typed values avoid dependence on JSON field order or whitespace.
        String digest = db.queryForObject("""
            SELECT encode(sha256(convert_to(jsonb_build_array('UPI','DUES',?::bigint,
                ?::text,?::date)::text, 'UTF8')), 'hex')
            """, String.class, paise, reference, paidOn);
        var existing = db.query("""
            SELECT actor_id, route, request_digest, transition_status, response_status,
                   response->>'id' AS payment_id, response->>'status' AS status,
                   response->>'amountPaise' AS amount
            FROM operations WHERE fund_id=? AND idempotency_key=?
            """, (rs, i) -> {
                if (!actor.equals(rs.getObject("actor_id", UUID.class))
                        || !"Submit".equals(rs.getString("route"))
                        || !digest.equals(rs.getString("request_digest")))
                    throw new Problem(409, "KEY_CONFLICT", "Key already used with different input.");
                if (!"COMPLETED".equals(rs.getString("transition_status")) || rs.getInt("response_status") != 201)
                    throw new Problem(409, "OPERATION_CONFLICT", "Refresh before retrying.");
                return new Result(UUID.fromString(rs.getString("payment_id")),
                                  rs.getString("status"), rs.getString("amount"));
            }, fund, key);
        if (!existing.isEmpty()) return existing.getFirst();

        Result result = new Result(UUID.randomUUID(), "SUBMITTED", Long.toString(paise));
        db.update("""
            INSERT INTO operations (fund_id, actor_id, route, request_digest, idempotency_key,
                                    transition_status, response_status, response)
            VALUES (?, ?, 'Submit', ?, ?, 'COMPLETED', 201,
                    jsonb_build_object('id', ?::uuid, 'status', ?::text, 'amountPaise', ?::text))
            """, fund, actor, digest, key, result.id(), result.status(), result.amountPaise());
        int inserted = db.update("""
            INSERT INTO payments (id, fund_id, membership_id, purpose, method, amount,
                                  upi_ref, paid_on, recorded_by, idempotency_key, payer_role)
            VALUES (?, ?, ?, 'DUES', 'UPI', ?, ?, ?, ?, ?, ?)
            ON CONFLICT (fund_id, upi_ref) WHERE status <> 'REJECTED' DO NOTHING
            """, result.id(), fund, payer.membershipId(), paise, reference, paidOn, actor, key, payer.role());
        if (inserted != 1)
            throw new Problem(409, "REFERENCE_CONFLICT", "Payment reference already submitted.");
        return result;
    }
}
