package dev.apna.financial;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PaymentReversals {
    private static final Set<String> RECEIPT_TYPES = Set.of("CONTRIBUTION", "INTEREST", "PENALTY", "ADVANCE_IN");
    record Receipt(UUID id, UUID paymentId, String status, String amountPaise, LocalDate effectiveOn) {}

    private record Account(long cash, long reserved, long waitingExits) {}
    private record Request(UUID id, UUID entry, UUID requester, LocalDate effectiveOn) {}
    private record Original(UUID id, String type, long amount, LocalDate date, long allocated) {}

    private final JdbcTemplate db;
    private final PaymentQueries queries;
    private final ObjectMapper json;

    PaymentReversals(JdbcTemplate db, PaymentQueries queries, ObjectMapper json) {
        this.db = db;
        this.queries = queries;
        this.json = json;
    }

    @Transactional
    public Receipt decide(UUID fund, UUID entry, UUID actor, FundAccess.Snapshot reviewer, UUID key,
                          String reason, LocalDate today) {
        boolean confirm = reason == null;
        String requiredRole = confirm ? "VICE_ADMIN" : "ADMIN";
        if (!requiredRole.equals(reviewer.role())) throw forbidden();

        var account = db.query("""
            SELECT cash,reserved,waiting_exits FROM fund_accounts WHERE fund_id=? FOR UPDATE
            """, (rs, i) -> new Account(rs.getLong(1), rs.getLong(2), rs.getLong(3)), fund)
            .stream().findFirst().orElseThrow(Problem::missing);
        UUID paymentId = paymentFor(fund, entry);
        var payment = queries.payment(fund, paymentId);
        if (!reviewer.effectiveRoster().contains(payment.membership())) throw conflict("REVERSAL_REVIEW_REQUIRED");

        String route = confirm ? "ConfirmPaymentReversal" : "ReversePayment";
        String digest = db.queryForObject("""
            SELECT encode(sha256(convert_to(jsonb_build_array(?::uuid,?::text)::text,'UTF8')), 'hex')
            """, String.class, entry, reason);
        var replay = replay(fund, actor, key, route, digest);
        if (replay != null) return replay;

        var existing = request(fund, paymentId);
        if ("REVERSED".equals(payment.status()) || (existing != null && existing.effectiveOn() != null))
            throw conflict("ALREADY_REVERSED");
        if (!"CONFIRMED".equals(payment.status())) throw conflict("REVERSAL_NOT_SUPPORTED");

        UUID operation = UUID.randomUUID();
        if (confirm) {
            if (existing == null || !entry.equals(existing.entry())) throw Problem.missing();
            if (existing.requester().equals(reviewer.membershipId())
                    || payment.membership().equals(reviewer.membershipId())) throw forbidden();
            recordOperation(fund, actor, key, operation, route, digest,
                new Receipt(existing.id(), paymentId, "POSTED", Long.toString(payment.amount()), today));
            return post(fund, payment, existing, operation, account, reviewer.effectiveRoster(), today);
        }

        if (existing != null) throw conflict("REVERSAL_PENDING");
        boolean requiresReview = reviewer.membershipId().equals(payment.membership())
            || "ADMIN".equals(payment.payerRole())
            || ("ADMIN".equals(payment.cashRecorderRole()) && payment.membership().equals(payment.cashRecorder()));
        var receipt = new Receipt(operation, paymentId, requiresReview ? "PENDING" : "POSTED",
            Long.toString(payment.amount()), requiresReview ? null : today);
        recordOperation(fund, actor, key, operation, route, digest, receipt);
        db.update("""
            INSERT INTO payment_reversals(id,fund_id,payment_id,original_entry_id,reason,requested_by_membership_id)
            VALUES (?,?,?,?,?,?)
            """, operation, fund, paymentId, entry, reason, reviewer.membershipId());
        if (requiresReview) return receipt;
        return post(fund, payment, new Request(operation, entry, reviewer.membershipId(), null),
            operation, account, reviewer.effectiveRoster(), today);
    }

    private UUID paymentFor(UUID fund, UUID entry) {
        return db.query("""
            SELECT source_type,source_id,entry_type,direction FROM ledger_entries WHERE fund_id=? AND id=?
            """, (rs, i) -> {
                if (!"PAYMENT".equals(rs.getString(1)) || !RECEIPT_TYPES.contains(rs.getString(3))
                        || !"IN".equals(rs.getString(4))) throw conflict("REVERSAL_NOT_SUPPORTED");
                return rs.getObject(2, UUID.class);
            }, fund, entry).stream().findFirst().orElseThrow(Problem::missing);
    }

    private Request request(UUID fund, UUID payment) {
        return db.query("""
            SELECT id,original_entry_id,requested_by_membership_id,effective_date
            FROM payment_reversals WHERE fund_id=? AND payment_id=?
            """, (rs, i) -> new Request(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, LocalDate.class)),
            fund, payment).stream().findFirst().orElse(null);
    }

    private Receipt replay(UUID fund, UUID actor, UUID key, String route, String digest) {
        return db.query("""
            SELECT actor_id,route,request_digest,transition_status,response_status,response
            FROM operations WHERE fund_id=? AND idempotency_key=?
            """, (rs, i) -> {
                if (!actor.equals(rs.getObject(1, UUID.class)) || !route.equals(rs.getString(2))
                        || !digest.equals(rs.getString(3))) throw conflict("KEY_CONFLICT");
                if (!"COMPLETED".equals(rs.getString(4)) || rs.getInt(5) != 200) throw conflict("OPERATION_CONFLICT");
                return parseReceipt(rs.getString(6));
            }, fund, key).stream().findFirst().orElse(null);
    }

    private void recordOperation(UUID fund, UUID actor, UUID key, UUID op, String route, String digest, Receipt receipt) {
        db.update("""
            INSERT INTO operations(id,fund_id,actor_id,route,request_digest,idempotency_key,
                                   transition_status,response_status,response)
            VALUES (?,?,?,?,?,?,'COMPLETED',200,?::jsonb)
            """, op, fund, actor, route, digest, key, json.valueToTree(receipt).toString());
    }

    private Receipt parseReceipt(String payload) {
        try {
            return json.readValue(payload, Receipt.class);
        } catch (JsonProcessingException corruptReceipt) {
            throw Problem.unavailable();
        }
    }

    private Receipt post(UUID fund, PaymentQueries.Payment payment, Request request, UUID operation,
                         Account account, Set<UUID> roster, LocalDate today) {
        if (payment.amount() > account.cash() - account.reserved() - account.waitingExits())
            throw conflict("INSUFFICIENT_CASH");
        var originals = originals(fund, payment);
        long total = 0;
        for (var original : originals) {
            if (original.allocated() != original.amount() || !original.date().equals(payment.paidOn())
                    || original.date().isAfter(today))
                throw conflict("UNBALANCED");
            total = Math.addExact(total, original.amount());
            if ("ADVANCE_IN".equals(original.type())) requireUnspent(fund, payment.membership(), original.date());
        }
        boolean allocationsMatch = db.queryForObject("""
            SELECT coalesce(sum(amount),0)=? FROM payment_allocations WHERE fund_id=? AND payment_id=?
            """, Boolean.class, payment.amount(), fund, payment.id());
        if (total != payment.amount() || !allocationsMatch) throw conflict("UNBALANCED");
        reopenCharges(fund, payment.id());
        long residual = 0;
        for (var original : originals) {
            UUID correction = db.queryForObject("""
                INSERT INTO ledger_entries(fund_id,operation_id,entry_type,direction,amount,membership_id,
                                            source_type,source_id,effective_date,reverses_id)
                VALUES (?,?,'REVERSAL','OUT',?,?,'PAYMENT_REVERSAL',?,?,?) RETURNING id
                """, UUID.class, fund, operation, original.amount(), payment.membership(),
                request.id(), today, original.id());
            if ("INTEREST".equals(original.type()) || "PENALTY".equals(original.type())) {
                residual = Math.addExact(residual, reverseShares(fund, original, correction, roster));
            }
        }
        db.update("UPDATE fund_accounts SET cash=cash-?,residual=residual-?,version=version+1 WHERE fund_id=?",
            payment.amount(), residual, fund);
        db.update("UPDATE payments SET status='REVERSED' WHERE fund_id=? AND id=?", fund, payment.id());
        db.update("UPDATE payment_reversals SET posting_operation_id=?,effective_date=? WHERE fund_id=? AND id=?",
            operation, today, fund, request.id());
        if (!LedgerBalance.reconciles(db, fund)) throw conflict("UNBALANCED");
        return new Receipt(request.id(), payment.id(), "POSTED", Long.toString(payment.amount()), today);
    }

    private List<Original> originals(UUID fund, PaymentQueries.Payment payment) {
        return db.query("""
            SELECT l.id,l.entry_type,l.amount,l.effective_date,l.membership_id,l.direction,
                (SELECT coalesce(sum(x.amount),0) FROM payment_allocations x
                 WHERE x.fund_id=l.fund_id AND x.payment_id=? AND x.ledger_entry_id=l.id AND x.kind=l.entry_type)
            FROM ledger_entries l WHERE l.fund_id=? AND l.source_type='PAYMENT' AND l.source_id=?
            ORDER BY l.id
            """, (rs, i) -> {
                if (!RECEIPT_TYPES.contains(rs.getString(2)) || !"IN".equals(rs.getString(6))
                        || !payment.membership().equals(rs.getObject(5, UUID.class)))
                    throw conflict("UNBALANCED");
                return new Original(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3),
                    rs.getObject(4, LocalDate.class), rs.getLong(7));
            }, payment.id(), fund, payment.id());
    }

    private void reopenCharges(UUID fund, UUID payment) {
        int expected = db.queryForObject("""
            SELECT count(*) FROM payment_allocations WHERE fund_id=? AND payment_id=? AND charge_id IS NOT NULL
            """, Integer.class, fund, payment);
        int affected = db.update("""
            UPDATE charges c SET paid_amount=c.paid_amount-a.amount
            FROM payment_allocations a JOIN payments p ON (p.fund_id,p.id)=(a.fund_id,a.payment_id)
            WHERE c.fund_id=a.fund_id AND c.id=a.charge_id AND c.membership_id=p.membership_id
                AND a.fund_id=? AND a.payment_id=? AND c.paid_amount>=a.amount AND c.type=a.kind
            """, fund, payment);
        if (expected != affected) throw conflict("UNBALANCED");
    }

    private void requireUnspent(UUID fund, UUID member, LocalDate recordedOn) {
        // Advances are currently pooled. Without lot attribution, a later use or refund
        // makes it unsafe to say which receipt still funds the available balance.
        boolean spent = db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM ledger_entries WHERE fund_id=? AND membership_id=?
                AND effective_date>=? AND entry_type IN ('ADVANCE_USED','ADVANCE_REFUND'))
            """, Boolean.class, fund, member, recordedOn);
        if (spent) throw conflict("REVERSAL_REVIEW_REQUIRED");
    }

    private record Share(UUID member, long amount) {}

    private long reverseShares(UUID fund, Original original, UUID correction, Set<UUID> active) {
        var shares = db.query("""
            SELECT membership_id,amount FROM income_shares WHERE fund_id=? AND ledger_entry_id=?
            """, (rs, i) -> new Share(rs.getObject(1, UUID.class), rs.getLong(2)), fund, original.id());
        long allocated = 0;
        for (var share : shares) {
            if (!active.contains(share.member())) throw conflict("REVERSAL_REVIEW_REQUIRED");
            if (share.amount() <= 0) throw conflict("UNBALANCED");
            allocated = Math.addExact(allocated, share.amount());
            db.update("INSERT INTO income_shares(fund_id,ledger_entry_id,membership_id,amount) VALUES (?,?,?,?)",
                fund, correction, share.member(), -share.amount());
        }
        if (allocated > original.amount()) throw conflict("UNBALANCED");
        return original.amount() - allocated;
    }

    private static Problem forbidden() {
        return new Problem(403, "FORBIDDEN", "Independent reversal authority required.");
    }

    private static Problem conflict(String code) {
        return new Problem(409, code, switch (code) {
            case "INSUFFICIENT_CASH" -> "Available cash cannot cover the reversal.";
            case "REVERSAL_REVIEW_REQUIRED" -> "This payment needs manual review before correction.";
            case "ALREADY_REVERSED" -> "This payment already has a posted reversal.";
            case "REVERSAL_PENDING" -> "This payment already has a reversal awaiting review.";
            case "REVERSAL_NOT_SUPPORTED" -> "Only confirmed payment receipts can be reversed.";
            case "UNBALANCED" -> "Fund balances do not reconcile. No changes saved.";
            case "KEY_CONFLICT" -> "Key already used with different input.";
            default -> "Refresh the payment before continuing.";
        });
    }
}
