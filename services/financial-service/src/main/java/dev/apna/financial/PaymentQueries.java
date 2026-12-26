package dev.apna.financial;

import java.time.LocalDate;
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
    record Payment(UUID id, UUID actor, UUID membership, LocalDate paidOn, long amount,
                   String status, String reference, String payerRole) {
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
            SELECT id, recorded_by, membership_id, paid_on, amount, status, upi_ref, payer_role
            FROM payments WHERE fund_id=? AND (?::uuid IS NULL OR id=?)
            ORDER BY paid_on, id
            """, (rs, i) -> new Payment(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, LocalDate.class), rs.getLong(5),
                rs.getString(6), rs.getString(7), rs.getString(8)), fund, id, id);
    }

    Payment payment(UUID fund, UUID id) {
        return payments(fund, id).stream().findFirst().orElseThrow(Problem::missing);
    }

    Items<Review> review(UUID fund, UUID viewer, FundAccess.Snapshot member) {
        return new Items<>(payments(fund, null).stream().map(p -> {
            boolean visible = p.actor().equals(viewer) || p.canReview(viewer, member);
            String ref = p.reference();
            String masked = "********" + (ref.length() > 4 ? ref.substring(ref.length() - 4) : "");
            return new Review(p.id(), p.status(), Long.toString(p.amount()), p.paidOn(), visible ? ref : masked);
        }).toList());
    }
}
