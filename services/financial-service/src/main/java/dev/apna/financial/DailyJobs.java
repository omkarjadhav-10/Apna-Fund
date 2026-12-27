package dev.apna.financial;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DailyJobs {
    record Receipt(UUID fundId, LocalDate businessDate, UUID runId, long rosterVersion,
                   int contributionsCreated, int interestCreated, int penaltiesCreated,
                   String advancesAppliedPaise) {}

    private record Rules(long contribution, int deadline, int grace, long penalty, Long cap) {}
    private record Deferred(UUID membership, LocalDate date, long amount) {}
    private record Due(UUID id, String type, long amount) {}
    private record Loan(UUID id, UUID member, long principal, int rate) {}

    private final JdbcTemplate db;
    DailyJobs(JdbcTemplate db) { this.db = db; }

    Receipt completed(UUID fund, LocalDate date, long roster) {
        var rows = db.query("""
            SELECT id, roster_version, contributions_created, interest_created, penalties_created, advances_applied
            FROM job_runs WHERE fund_id=? AND business_date=?
            """, (rs, i) -> new Receipt(fund, date, rs.getObject(1, UUID.class), rs.getLong(2),
                rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getString(6)), fund, date);
        if (rows.isEmpty()) return null;
        var receipt = rows.getFirst();
        if (receipt.rosterVersion() != roster) throw conflict("KEY_CONFLICT");
        return receipt;
    }

    @Transactional
    public Receipt run(UUID fund, LocalDate date, long roster, FundAccess.DailyRoster snapshot) {
        var account = db.queryForList("""
            SELECT outstanding_principal FROM fund_accounts WHERE fund_id=? FOR UPDATE
            """, Long.class, fund);
        if (account.isEmpty()) throw Problem.missing();
        var replay = completed(fund, date, roster);
        if (replay != null) return replay;

        LocalDate first = snapshot.firstFinancialDate();
        if (date.isBefore(first)) throw SetupFields.invalid();
        if (snapshot.rosterVersion() != roster) throw conflict("STALE_VERSION");
        db.query("""
            SELECT b.cutoff, s.id FROM opening_batches b
            LEFT JOIN opening_seals s ON (s.fund_id,s.batch_id,s.batch_version,s.roster_version)
                                        =(b.fund_id,b.id,b.version,b.roster_version)
            WHERE b.fund_id=?
            """, (rs, i) -> {
                var cutoff = rs.getObject(1, LocalDate.class);
                if (rs.getObject(2) == null || cutoff == null || !first.isAfter(cutoff)) throw Problem.missing();
                return cutoff;
            }, fund);
        LocalDate last = db.queryForObject("SELECT max(business_date) FROM job_runs WHERE fund_id=?",
            LocalDate.class, fund);
        if (!date.equals(last == null ? first : last.plusDays(1))) throw conflict("PREDECESSOR_PENDING");
        var rules = rules(fund, date);

        UUID run = UUID.randomUUID();
        db.update("""
            INSERT INTO operations (id,fund_id,actor_id,route,request_digest,idempotency_key,
                                    transition_status,response_status,response)
            VALUES (?, ?, '00000000-0000-0000-0000-000000000000', 'RunFinancialDay', ?, ?,
                    'PENDING', null, null)
            """, run, fund, date + "/" + roster, run);

        int contributions = 0;
        int interest = 0;
        long advances = 0;
        if (date.getDayOfMonth() == 1) {
            for (UUID member : snapshot.effectiveRoster().stream().sorted().toList()) {
                contributions += charge(fund, member, date, "CONTRIBUTION", null, rules.contribution());
            }
            interest = assessInterest(fund, date, snapshot, account.getFirst());
        }

        if (date.getDayOfMonth() == 1) {
            for (UUID member : snapshot.effectiveRoster().stream().sorted().toList()) {
                advances = Math.addExact(advances, applyAdvance(fund, run, member, date));
            }
        }
        int penalties = assessPenalties(fund, date, snapshot, rules);
        if (!LedgerBalance.reconciles(db, fund)) throw conflict("UNBALANCED");
        db.update("""
            INSERT INTO job_runs VALUES (?,?,?,?,?,?,?,?)
            """, fund, date, roster, run, contributions, interest, penalties, advances);
        db.update("""
            UPDATE operations SET transition_status='COMPLETED', response_status=200,
                response=jsonb_build_object('runId', ?::uuid) WHERE fund_id=? AND id=?
            """, run, fund, run);
        return new Receipt(fund, date, run, roster, contributions, interest, penalties, Long.toString(advances));
    }

    private Rules rules(UUID fund, LocalDate date) {
        return db.query("""
            SELECT contribution, deadline_day, grace_days, penalty_per_day, penalty_monthly_cap
            FROM fund_rules WHERE fund_id=? AND effective_from<=? ORDER BY effective_from DESC LIMIT 1
            """, (rs, i) -> new Rules(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getLong(4),
                rs.getObject(5, Long.class)), fund, date).stream().findFirst()
            .orElseThrow(() -> conflict("RULE_HISTORY_INCOMPLETE"));
    }

    private int charge(UUID fund, UUID member, LocalDate date, String type, UUID loan, long amount) {
        if (amount == 0) return 0;
        return db.update("""
            INSERT INTO charges(fund_id,membership_id,type,cycle_month,charge_date,loan_id,amount)
            VALUES (?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
            """, fund, member, type, date.withDayOfMonth(1), date, loan, amount);
    }

    private int assessInterest(UUID fund, LocalDate date, FundAccess.DailyRoster snapshot, long principal) {
        // The sealed opening is the only loan source in this slice. A later loan provider
        // must supply principal effective at the start of the cycle before changing this.
        var loans = db.query("""
            SELECT (l->>'loanId')::uuid, m.membership_id, (l->>'outstandingPaise')::bigint,
                   (l->>'interestRateBps')::int
            FROM opening_seals s JOIN opening_members m
              ON (m.fund_id,m.batch_id,m.batch_version)=(s.fund_id,s.batch_id,s.batch_version)
            CROSS JOIN LATERAL jsonb_array_elements(m.figures->'loans') AS l
            WHERE s.fund_id=?
            """, (rs, i) -> new Loan(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getLong(3), rs.getInt(4)), fund);
        long known = 0;
        int created = 0;
        for (var loan : loans) {
            known = Math.addExact(known, loan.principal());
            if (!snapshot.effectiveRoster().contains(loan.member())) throw conflict("POLICY_UNRESOLVED");
            long amount = BigDecimal.valueOf(loan.principal()).multiply(BigDecimal.valueOf(loan.rate()))
                .movePointLeft(4).setScale(0, RoundingMode.HALF_UP).longValueExact();
            created += charge(fund, loan.member(), date, "INTEREST", loan.id(), amount);
        }
        if (known != principal) throw conflict("POLICY_UNRESOLVED");
        return created;
    }

    private int assessPenalties(UUID fund, LocalDate date, FundAccess.DailyRoster snapshot, Rules rules) {
        int created = 0;
        for (var deferred : db.query("""
            SELECT membership_id,business_date,amount FROM deferred_penalties
            WHERE fund_id=? ORDER BY business_date,membership_id
            """, (rs, i) -> new Deferred(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                rs.getLong(3)), fund)) {
            int state = penaltyState(fund, deferred.membership(), deferred.date(), false);
            if (state == 2) continue;
            if (state == 1) created += charge(fund, deferred.membership(), deferred.date(),
                "PENALTY", null, deferred.amount());
            db.update("DELETE FROM deferred_penalties WHERE fund_id=? AND membership_id=? AND business_date=?",
                fund, deferred.membership(), deferred.date());
        }
        if (rules.penalty() == 0) return created;
        for (UUID member : snapshot.effectiveRoster()) {
            int state = penaltyState(fund, member, date, rules.cap() != null);
            if (state == 0) continue;
            long amount = rules.penalty();
            if (rules.cap() != null) {
                long assessed = db.queryForObject("""
                    SELECT coalesce(sum(amount),0) FROM charges
                    WHERE fund_id=? AND membership_id=? AND cycle_month=? AND type='PENALTY'
                    """, Long.class, fund, member, date.withDayOfMonth(1));
                amount = Math.min(amount, Math.max(0, rules.cap() - assessed));
                if (amount == 0) continue;
                if (state == 2) throw conflict("POLICY_UNRESOLVED");
            }
            if (state == 2) {
                db.update("""
                    INSERT INTO deferred_penalties(fund_id,membership_id,business_date,amount) VALUES (?,?,?,?)
                    """, fund, member, date, amount);
            } else {
                created += charge(fund, member, date, "PENALTY", null, amount);
            }
        }
        return created;
    }

    // 0 has no overdue principal dues, 1 assesses, 2 waits for a covering payment.
    private int penaltyState(UUID fund, UUID member, LocalDate date, boolean capped) {
        var dues = db.query("""
            SELECT c.type,c.cycle_month,c.waived_amount,
                c.amount - coalesce((SELECT sum(x.amount) FROM payment_allocations x
                    JOIN payments p ON (p.fund_id,p.id)=(x.fund_id,x.payment_id)
                    WHERE x.fund_id=c.fund_id AND x.charge_id=c.id AND p.status='CONFIRMED' AND p.paid_on<?),0)
                - coalesce((SELECT sum(x.amount) FROM advance_applications x
                    WHERE x.fund_id=c.fund_id AND x.charge_id=c.id AND x.business_date<=?),0) AS due
            FROM charges c WHERE c.fund_id=? AND c.membership_id=? AND c.charge_date<=?
                AND c.type IN ('CONTRIBUTION','INTEREST','PENALTY')
            """, (rs, i) -> {
                if (rs.getLong(3) != 0) throw conflict("POLICY_UNRESOLVED");
                return new PenaltyDue(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getLong(4));
            }, date, date, fund, member, date);
        long overdue = 0;
        long coverage = 0;
        for (var due : dues) {
            if (due.amount() <= 0) continue;
            if (due.type().equals("PENALTY")) {
                coverage = Math.addExact(coverage, due.amount());
                continue;
            }
            var rule = rules(fund, due.month());
            if (rule.deadline() > due.month().lengthOfMonth()) throw conflict("POLICY_UNRESOLVED");
            if (date.isAfter(due.month().withDayOfMonth(rule.deadline()).plusDays(rule.grace()))) {
                if (capped && !due.month().equals(date.withDayOfMonth(1))) throw conflict("POLICY_UNRESOLVED");
                overdue = Math.addExact(overdue, due.amount());
            }
        }
        if (overdue == 0) return 0;
        // A covering payment suspends days after its actual payment date.
        boolean pending = db.queryForObject("""
            SELECT EXISTS (SELECT FROM payments WHERE fund_id=? AND membership_id=?
                AND status='SUBMITTED' AND paid_on<? AND amount>=?)
            """, Boolean.class, fund, member, date, Math.addExact(overdue, coverage));
        return pending ? 2 : 1;
    }

    private record PenaltyDue(String type, LocalDate month, long amount) {}

    private long applyAdvance(UUID fund, UUID run, UUID member, LocalDate date) {
        long remaining = db.queryForObject("""
            SELECT coalesce(sum(CASE WHEN entry_type='ADVANCE_IN' THEN amount ELSE -amount END),0)
            FROM ledger_entries WHERE fund_id=? AND membership_id=? AND effective_date<=?
                AND entry_type IN ('ADVANCE_IN','ADVANCE_USED')
            """, Long.class, fund, member, date);
        if (remaining < 0) throw conflict("UNBALANCED");
        long applied = 0;
        if (remaining > 0) {
            var charges = db.query("""
                SELECT id,type,amount-paid_amount-waived_amount FROM charges
                WHERE fund_id=? AND membership_id=? AND charge_date<=? AND status<>'SETTLED'
                ORDER BY CASE type WHEN 'PENALTY' THEN 0 WHEN 'INTEREST' THEN 1 ELSE 2 END, charge_date,id
                """, (rs, i) -> new Due(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)),
                fund, member, date);
            for (var due : charges) {
                if (remaining == 0) break;
                // Interest and penalty receipts need income shares. Never skip them.
                if (!due.type().equals("CONTRIBUTION")) throw conflict("POLICY_UNRESOLVED");
                long amount = Math.min(remaining, due.amount());
                db.update("UPDATE charges SET paid_amount=paid_amount+? WHERE fund_id=? AND id=?",
                    amount, fund, due.id());
                db.update("INSERT INTO advance_applications VALUES (?,?,?,?,?)", fund, run, due.id(), date, amount);
                remaining -= amount;
                applied = Math.addExact(applied, amount);
            }
        }
        if (applied > 0) {
            journal(fund, run, member, date, "ADVANCE_USED", "OUT", applied);
            journal(fund, run, member, date, "CONTRIBUTION", "IN", applied);
        }
        return applied;
    }

    private void journal(UUID fund, UUID run, UUID member, LocalDate date, String type, String direction, long amount) {
        db.update("""
            INSERT INTO ledger_entries (fund_id,operation_id,entry_type,direction,amount,membership_id,source_type,
                                        source_id,effective_date)
            VALUES (?,?,?,?,?,?,'DAILY_JOB',?,?)
            """, fund, run, type, direction, amount, member, run, date);
    }

    private static Problem conflict(String code) {
        return new Problem(409, code, "Daily cycle cannot proceed with the current state.");
    }
}
