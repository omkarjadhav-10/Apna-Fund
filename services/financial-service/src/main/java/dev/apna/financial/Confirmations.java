package dev.apna.financial;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Confirmations {
    private record Charge(UUID id, String type, long due) {}
    private record Share(UUID charge, long amount) {}

    private final JdbcTemplate db;
    private final PaymentQueries queries;
    private final Clock clock;

    Confirmations(JdbcTemplate db, PaymentQueries queries, Clock clock) {
        this.db = db;
        this.queries = queries;
        this.clock = clock;
    }

    @Transactional
    public Submissions.Result confirm(UUID fund, UUID actor, UUID key, PaymentQueries.Payment reviewed) {
        return decide(fund, actor, key, reviewed, null, null);
    }

    @Transactional
    public Submissions.Result confirmCash(UUID fund, UUID actor, UUID key, PaymentQueries.Payment reviewed,
                                          Set<UUID> paidRoster) {
        return decide(fund, actor, key, reviewed, paidRoster, null);
    }

    @Transactional
    public Submissions.Result disputeCash(UUID fund, UUID actor, UUID key, PaymentQueries.Payment reviewed,
                                          String reason) {
        return decide(fund, actor, key, reviewed, null, reason);
    }

    private Submissions.Result decide(UUID fund, UUID actor, UUID key, PaymentQueries.Payment reviewed,
                                      Set<UUID> paidRoster, String reason) {
        var accounts = db.queryForList("SELECT cash FROM fund_accounts WHERE fund_id=? FOR UPDATE",
                                       Long.class, fund);
        if (accounts.isEmpty()) throw Problem.missing();
        var payment = queries.payment(fund, reviewed.id());
        if (payment.actor().equals(actor)) throw new Problem(403, "FORBIDDEN", "Independent review required.");
        boolean dispute = reason != null;
        String route = dispute ? "DisputeCash" : "Confirm";
        String digest = dispute
            ? db.queryForObject("""
                SELECT encode(sha256(convert_to(jsonb_build_array(?::uuid,?::text)::text,'UTF8')), 'hex')
                """, String.class, payment.id(), reason)
            : db.queryForObject("SELECT encode(sha256(uuid_send(?::uuid)), 'hex')", String.class, payment.id());
        var prior = db.query("""
            SELECT actor_id, route, request_digest, response->>'id', response->>'status',
                   response->>'amountPaise', transition_status, response_status
            FROM operations WHERE fund_id=? AND idempotency_key=?
            """, (rs, i) -> {
                if (!actor.equals(rs.getObject(1, UUID.class)) || !route.equals(rs.getString(2))
                        || !digest.equals(rs.getString(3)))
                    throw new Problem(409, "KEY_CONFLICT", "Key already used with different input.");
                if (!"COMPLETED".equals(rs.getString(7)) || rs.getInt(8) != 200)
                    throw new Problem(409, "OPERATION_CONFLICT", "Refresh before retrying.");
                return new Submissions.Result(UUID.fromString(rs.getString(4)), rs.getString(5), rs.getString(6));
            }, fund, key);
        if (!prior.isEmpty()) return prior.getFirst();
        if (!payment.equals(reviewed) || !"SUBMITTED".equals(payment.status()))
            throw new Problem(409, "ALREADY_DECIDED", "Refresh this payment before continuing.");
        if (!dispute && (payment.amount() <= 0 || payment.amount() > Long.MAX_VALUE - accounts.getFirst()))
            throw Problem.invalid();
        if (payment.cash() != (dispute || paidRoster != null)) throw Problem.invalid();

        String status = dispute ? "DISPUTED" : "CONFIRMED";
        var result = new Submissions.Result(payment.id(), status, Long.toString(payment.amount()));
        UUID operation = db.queryForObject("""
            INSERT INTO operations (fund_id, actor_id, route, request_digest, idempotency_key,
                                    transition_status, response_status, response)
            VALUES (?, ?, ?, ?, ?, 'COMPLETED', 200,
                    jsonb_build_object('id', ?::uuid, 'status', ?::text, 'amountPaise', ?::text))
            RETURNING id
            """, UUID.class, fund, actor, route, digest, key, payment.id(), status, result.amountPaise());

        if (dispute) {
            if (db.update("""
                UPDATE payments SET status='DISPUTED', disputed_by=?, disputed_at=?, dispute_reason=?
                WHERE fund_id=? AND id=? AND status='SUBMITTED' AND recorded_by<>?
                """, actor, OffsetDateTime.now(clock), reason, fund, payment.id(), actor) != 1)
                throw new Problem(409, "ALREADY_DECIDED", "Refresh this payment before continuing.");
            return result;
        }
        allocate(fund, operation, payment, paidRoster);
        if (db.update("""
            UPDATE payments SET status='CONFIRMED', confirmed_by=?, confirmed_at=?
            WHERE fund_id=? AND id=? AND status='SUBMITTED' AND recorded_by<>?
            """, actor, OffsetDateTime.now(clock), fund, payment.id(), actor) != 1)
            throw new Problem(409, "ALREADY_DECIDED", "Refresh this payment before continuing.");
        db.update("UPDATE fund_accounts SET cash=cash+?, version=version+1 WHERE fund_id=?",
                  payment.amount(), fund);
        reconcile(fund, payment.id());
        return result;
    }

    private void allocate(UUID fund, UUID operation, PaymentQueries.Payment payment, Set<UUID> paidRoster) {
        var charges = db.query("""
            SELECT id, type, amount-paid_amount-waived_amount FROM charges
            WHERE fund_id=? AND membership_id=? AND status<>'SETTLED' AND charge_date<=?
            ORDER BY CASE type WHEN 'PENALTY' THEN 0 WHEN 'INTEREST' THEN 1 ELSE 2 END,charge_date,id FOR UPDATE
            """, (rs, i) -> new Charge(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)),
            fund, payment.membership(), payment.paidOn());
        // Pending catch-up has its own payment and activation flow.
        if (charges.stream().anyMatch(c -> "CATCH_UP".equals(c.type())
                || (paidRoster == null && !"CONTRIBUTION".equals(c.type()))))
            throw new Problem(409, "UNSUPPORTED_DUES", "This payment needs additional charge handling.");

        long remaining = payment.amount();
        var allocations = new LinkedHashMap<String, List<Share>>();
        for (Charge charge : charges) {
            if (remaining == 0) break;
            long applied = Math.min(remaining, charge.due());
            db.update("UPDATE charges SET paid_amount=paid_amount+? WHERE fund_id=? AND id=?",
                      applied, fund, charge.id());
            allocations.computeIfAbsent(charge.type(), ignored -> new ArrayList<>())
                .add(new Share(charge.id(), applied));
            remaining -= applied;
        }
        long residual = 0;
        for (var group : allocations.entrySet()) {
            long amount = group.getValue().stream().mapToLong(Share::amount).sum();
            UUID entry = post(fund, operation, payment, group.getKey(), amount, group.getValue());
            if ("PENALTY".equals(group.getKey()) || "INTEREST".equals(group.getKey())) {
                residual += IncomeShares.distribute(db, fund, entry, amount, paidRoster);
            }
        }
        if (residual > 0)
            db.update("UPDATE fund_accounts SET residual=residual+? WHERE fund_id=?", residual, fund);
        if (remaining > 0)
            post(fund, operation, payment, "ADVANCE_IN", remaining, List.of(new Share(null, remaining)));
    }

    private UUID post(UUID fund, UUID operation, PaymentQueries.Payment payment,
                      String kind, long amount, List<Share> shares) {
        UUID entry = db.queryForObject("""
            INSERT INTO ledger_entries (fund_id, operation_id, entry_type, direction, amount,
                                        membership_id, source_type, source_id, effective_date)
            VALUES (?, ?, ?, 'IN', ?, ?, 'PAYMENT', ?, ?) RETURNING id
            """, UUID.class, fund, operation, kind, amount, payment.membership(), payment.id(), payment.paidOn());
        for (Share share : shares) {
            db.update("""
                INSERT INTO payment_allocations (fund_id, payment_id, charge_id, ledger_entry_id, kind, amount)
                VALUES (?, ?, ?, ?, ?, ?)
                """, fund, payment.id(), share.charge(), entry, kind, share.amount());
        }
        return entry;
    }

    private void reconcile(UUID fund, UUID payment) {
        Boolean allocated = db.queryForObject("""
            SELECT p.amount = (SELECT sum(amount) FROM payment_allocations
                              WHERE fund_id=p.fund_id AND payment_id=p.id)
              AND p.amount = (SELECT sum(amount) FROM ledger_entries
                              WHERE fund_id=p.fund_id AND source_type='PAYMENT' AND source_id=p.id)
            FROM payments p WHERE p.fund_id=? AND p.id=?
            """, Boolean.class, fund, payment);
        if (!Boolean.TRUE.equals(allocated) || !LedgerBalance.reconciles(db, fund))
            throw new Problem(409, "UNBALANCED", "Fund balances do not reconcile. No changes saved.");
    }
}
