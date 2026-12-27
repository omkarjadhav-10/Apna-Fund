package dev.apna.financial;

import java.time.LocalDate;
import java.time.OffsetDateTime;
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
        return store(fund, actor, payer.membershipId(), payer.role(), key, paise, reference, paidOn, null);
    }

    @Transactional
    public Result recordCash(UUID fund, UUID actor, FundAccess.Snapshot recorder, UUID payer, UUID key,
                             long paise, LocalDate paidOn, OffsetDateTime recordedAt) {
        return store(fund, actor, payer, null, key, paise, null, paidOn,
            new CashRecorder(recorder.membershipId(), recorder.role(), recordedAt));
    }

    private record CashRecorder(UUID membership, String role, OffsetDateTime recordedAt) {}

    private Result store(UUID fund, UUID actor, UUID payer, String payerRole, UUID key, long paise,
                         String reference, LocalDate paidOn, CashRecorder recorder) {
        if (db.queryForList("SELECT id FROM fund_accounts WHERE fund_id=? FOR UPDATE",
                            UUID.class, fund).isEmpty()) throw Problem.missing();

        // Canonical typed values avoid dependence on JSON field order or whitespace.
        boolean cash = recorder != null;
        String digest = cash
            ? db.queryForObject("""
                SELECT encode(sha256(convert_to(jsonb_build_array('CASH','DUES',?::bigint,
                    ?::uuid,?::date)::text, 'UTF8')), 'hex')
                """, String.class, paise, payer, paidOn)
            : db.queryForObject("""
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
        if (cash) {
            db.update("""
                INSERT INTO payments(id,fund_id,membership_id,purpose,method,amount,paid_on,recorded_by,
                                     idempotency_key,created_at,cash_recorder_membership_id,cash_recorder_role)
                VALUES (?,?,?,'DUES','CASH',?,?,?,?,?,?,?)
                """, result.id(), fund, payer, paise, paidOn, actor, key, recorder.recordedAt(),
                recorder.membership(), recorder.role());
            return result;
        }
        int inserted = db.update("""
            INSERT INTO payments (id, fund_id, membership_id, purpose, method, amount,
                                  upi_ref, paid_on, recorded_by, idempotency_key, payer_role)
            VALUES (?, ?, ?, 'DUES', 'UPI', ?, ?, ?, ?, ?, ?)
            ON CONFLICT (fund_id, upi_ref) WHERE status <> 'REJECTED' DO NOTHING
            """, result.id(), fund, payer, paise, reference, paidOn, actor, key, payerRole);
        if (inserted != 1)
            throw new Problem(409, "REFERENCE_CONFLICT", "Payment reference already submitted.");
        return result;
    }
}
