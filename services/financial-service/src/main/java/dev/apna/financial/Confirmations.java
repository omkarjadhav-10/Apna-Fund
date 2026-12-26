package dev.apna.financial;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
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
        var accounts = db.queryForList("SELECT cash FROM fund_accounts WHERE fund_id=? FOR UPDATE",
                                       Long.class, fund);
        if (accounts.isEmpty()) throw Problem.missing();
        var payment = queries.payment(fund, reviewed.id());
        String digest = db.queryForObject("SELECT encode(sha256(uuid_send(?::uuid)), 'hex')",
                                         String.class, payment.id());
        var prior = db.query("""
            SELECT actor_id, route, request_digest, response->>'id', response->>'status',
                   response->>'amountPaise', transition_status, response_status
            FROM operations WHERE fund_id=? AND idempotency_key=?
            """, (rs, i) -> {
                if (!actor.equals(rs.getObject(1, UUID.class)) || !"Confirm".equals(rs.getString(2))
                        || !digest.equals(rs.getString(3)))
                    throw new Problem(409, "KEY_CONFLICT", "Key already used with different input.");
                if (!"COMPLETED".equals(rs.getString(7)) || rs.getInt(8) != 200)
                    throw new Problem(409, "OPERATION_CONFLICT", "Refresh before retrying.");
                return new Submissions.Result(UUID.fromString(rs.getString(4)), rs.getString(5), rs.getString(6));
            }, fund, key);
        if (!prior.isEmpty()) return prior.getFirst();
        if (!payment.equals(reviewed) || !"SUBMITTED".equals(payment.status()))
            throw new Problem(409, "ALREADY_DECIDED", "Refresh this payment before continuing.");
        if (payment.amount() <= 0 || payment.amount() > Long.MAX_VALUE - accounts.getFirst())
            throw Problem.invalid();

        var result = new Submissions.Result(payment.id(), "CONFIRMED", Long.toString(payment.amount()));
        UUID operation = db.queryForObject("""
            INSERT INTO operations (fund_id, actor_id, route, request_digest, idempotency_key,
                                    transition_status, response_status, response)
            VALUES (?, ?, 'Confirm', ?, ?, 'COMPLETED', 200,
                    jsonb_build_object('id', ?::uuid, 'status', 'CONFIRMED', 'amountPaise', ?::text))
            RETURNING id
            """, UUID.class, fund, actor, digest, key, payment.id(), result.amountPaise());

        allocate(fund, operation, payment);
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

    private void allocate(UUID fund, UUID operation, PaymentQueries.Payment payment) {
        var charges = db.query("""
            SELECT id, type, amount-paid_amount-waived_amount FROM charges
            WHERE fund_id=? AND membership_id=? AND status<>'SETTLED' AND charge_date<=?
            ORDER BY charge_date, id FOR UPDATE
            """, (rs, i) -> new Charge(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)),
            fund, payment.membership(), payment.paidOn());
        // Do not bypass higher-priority dues before their income-share postings exist.
        if (charges.stream().anyMatch(c -> !c.type().equals("CONTRIBUTION")))
            throw new Problem(409, "UNSUPPORTED_DUES", "This payment needs additional charge handling.");

        long remaining = payment.amount();
        var contributions = new ArrayList<Share>();
        for (Charge charge : charges) {
            if (remaining == 0) break;
            long applied = Math.min(remaining, charge.due());
            db.update("UPDATE charges SET paid_amount=paid_amount+? WHERE fund_id=? AND id=?",
                      applied, fund, charge.id());
            contributions.add(new Share(charge.id(), applied));
            remaining -= applied;
        }
        if (!contributions.isEmpty())
            post(fund, operation, payment, "CONTRIBUTION", payment.amount() - remaining, contributions);
        if (remaining > 0)
            post(fund, operation, payment, "ADVANCE_IN", remaining, List.of(new Share(null, remaining)));
    }

    private void post(UUID fund, UUID operation, PaymentQueries.Payment payment,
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
    }

    private void reconcile(UUID fund, UUID payment) {
        // Week one has only opening net, contributions and unused advances.
        Boolean balanced = db.queryForObject("""
            SELECT a.cash::numeric + a.outstanding_principal = a.opening_net::numeric +
                (SELECT coalesce(sum(l.amount),0) FROM ledger_entries l
                 WHERE l.fund_id=a.fund_id AND NOT l.is_opening
                   AND l.entry_type IN ('CONTRIBUTION','ADVANCE_IN') AND l.direction='IN')
              AND NOT EXISTS (SELECT 1 FROM ledger_entries l WHERE l.fund_id=a.fund_id
                  AND NOT l.is_opening AND (l.entry_type NOT IN ('CONTRIBUTION','ADVANCE_IN') OR l.direction<>'IN'))
              AND p.amount = (SELECT sum(amount) FROM payment_allocations
                              WHERE fund_id=a.fund_id AND payment_id=p.id)
              AND p.amount = (SELECT sum(amount) FROM ledger_entries
                              WHERE fund_id=a.fund_id AND source_type='PAYMENT' AND source_id=p.id)
            FROM fund_accounts a JOIN payments p USING (fund_id) WHERE a.fund_id=? AND p.id=?
            """, Boolean.class, fund, payment);
        if (!Boolean.TRUE.equals(balanced))
            throw new Problem(409, "UNBALANCED", "Fund balances do not reconcile. No changes saved.");
    }
}
