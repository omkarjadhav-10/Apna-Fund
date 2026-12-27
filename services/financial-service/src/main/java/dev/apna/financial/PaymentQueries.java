package dev.apna.financial;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class PaymentQueries {
    record Items<T>(List<T> items) {}
    record Entry(UUID id, String entryType, String amountPaise, LocalDate effectiveDate) {}
    record Dashboard(String cashPaise, String totalPaise, String duesPaise) {}
    record Review(UUID id, String status, String amountPaise, LocalDate paidOn, String upiRef) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record CashReview(UUID id, String method, String status, String amountPaise, LocalDate paidOn,
                      UUID payerMembershipId, UUID recordedByMembershipId, OffsetDateTime recordedAt,
                      String disputeReason) {}
    record Payment(UUID id, UUID actor, UUID membership, LocalDate paidOn, long amount,
                   String status, String reference, String payerRole, String method, OffsetDateTime recordedAt,
                   UUID cashRecorder, String cashRecorderRole, String disputeReason) {
        boolean cash() { return "CASH".equals(method); }
        boolean canReview(UUID viewer, FundAccess.Snapshot reviewer) {
            String required = "ADMIN".equals(payerRole) ? "VICE_ADMIN" : "ADMIN";
            return !actor.equals(viewer) && !membership.equals(reviewer.membershipId())
                && required.equals(reviewer.role())
                && reviewer.effectiveRoster().contains(membership);
        }
    }

    private final JdbcTemplate db;

    PaymentQueries(JdbcTemplate db) {
        this.db = db;
    }

    Dashboard dashboard(UUID fund, UUID membership) {
        return db.query("""
            SELECT cash, cash::numeric + outstanding_principal,
                   (SELECT coalesce(sum(amount-paid_amount-waived_amount),0)
                    FROM charges WHERE fund_id=? AND membership_id=?)
            FROM fund_accounts WHERE fund_id=?
            """, (rs, i) -> new Dashboard(rs.getString(1), rs.getString(2), rs.getString(3)),
            fund, membership, fund).stream().findFirst().orElseThrow(Problem::missing);
    }

    Items<Entry> ledger(UUID fund) {
        return new Items<>(db.query("""
            SELECT id, entry_type, amount, effective_date FROM ledger_entries
            WHERE fund_id=? ORDER BY effective_date, id
            """, (rs, i) -> new Entry(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getObject(4, LocalDate.class)), fund));
    }

    private List<Payment> payments(UUID fund, UUID id) {
        return db.query("""
            SELECT id, recorded_by, membership_id, paid_on, amount, status, upi_ref, payer_role, method,
                   created_at, cash_recorder_membership_id, cash_recorder_role, dispute_reason
            FROM payments WHERE fund_id=? AND (?::uuid IS NULL OR id=?)
            ORDER BY paid_on, id
            """, (rs, i) -> new Payment(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, LocalDate.class), rs.getLong(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                rs.getObject(10, OffsetDateTime.class), rs.getObject(11, UUID.class), rs.getString(12),
                rs.getString(13)), fund, id, id);
    }

    Payment payment(UUID fund, UUID id) {
        return payments(fund, id).stream().findFirst().orElseThrow(Problem::missing);
    }

    Items<Object> review(UUID fund, UUID viewer, FundAccess.Snapshot member) {
        return new Items<>(payments(fund, null).stream().<Object>map(p -> {
            if (p.cash()) {
                boolean participant = p.actor().equals(viewer) || p.membership().equals(member.membershipId())
                    || "ADMIN".equals(member.role()) || "VICE_ADMIN".equals(member.role());
                return new CashReview(p.id(), p.method(), p.status(), Long.toString(p.amount()), p.paidOn(),
                    participant ? p.membership() : null, participant ? p.cashRecorder() : null,
                    participant ? p.recordedAt() : null, participant ? p.disputeReason() : null);
            }
            boolean visible = p.actor().equals(viewer) || p.canReview(viewer, member);
            String ref = p.reference();
            String masked = "********" + (ref.length() > 4 ? ref.substring(ref.length() - 4) : "");
            return new Review(p.id(), p.status(), Long.toString(p.amount()), p.paidOn(), visible ? ref : masked);
        }).toList());
    }
}
