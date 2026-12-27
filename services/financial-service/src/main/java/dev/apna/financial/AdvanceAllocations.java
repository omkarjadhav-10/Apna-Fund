package dev.apna.financial;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AdvanceAllocations {
    private enum Kind { PENALTY, INTEREST, CONTRIBUTION }
    private record Due(UUID id, Kind kind, long amount) {}
    private record Application(UUID charge, long amount) {}

    private final JdbcTemplate db;

    AdvanceAllocations(JdbcTemplate db) {
        this.db = db;
    }

    // DailyJobs holds the Financial account row lock for this fund.
    @Transactional(propagation = Propagation.MANDATORY)
    public long apply(UUID fund, UUID run, LocalDate date, Set<UUID> roster) {
        long total = 0;
        long residual = 0;
        for (UUID member : roster.stream().sorted().toList()) {
            var allocations = plan(fund, member, date);
            long used = 0;
            for (var group : allocations.entrySet()) {
                var kind = group.getKey();
                long amount = group.getValue().stream().mapToLong(Application::amount).reduce(0, Math::addExact);
                UUID receipt = journal(fund, run, member, date, kind.name(), "IN", amount);
                for (var item : group.getValue()) {
                    db.update("UPDATE charges SET paid_amount=paid_amount+? WHERE fund_id=? AND id=?",
                        item.amount(), fund, item.charge());
                    db.update("""
                        INSERT INTO advance_applications(fund_id,run_id,charge_id,business_date,amount,
                            receipt_ledger_entry_id) VALUES (?,?,?,?,?,?)
                        """, fund, run, item.charge(), date, item.amount(), receipt);
                }
                if (kind != Kind.CONTRIBUTION) {
                    residual = Math.addExact(residual, distribute(fund, receipt, amount, roster));
                }
                used = Math.addExact(used, amount);
            }
            if (used > 0) {
                journal(fund, run, member, date, "ADVANCE_USED", "OUT", used);
                total = Math.addExact(total, used);
            }
        }
        if (residual > 0) {
            db.update("UPDATE fund_accounts SET residual=residual+? WHERE fund_id=?", residual, fund);
        }
        return total;
    }

    private EnumMap<Kind, List<Application>> plan(UUID fund, UUID member, LocalDate date) {
        var allocations = new EnumMap<Kind, List<Application>>(Kind.class);
        long remaining = db.queryForObject("""
            SELECT coalesce(sum(CASE WHEN entry_type='ADVANCE_IN' THEN amount ELSE -amount END),0)
            FROM ledger_entries WHERE fund_id=? AND membership_id=? AND effective_date<=?
                AND entry_type IN ('ADVANCE_IN','ADVANCE_USED')
            """, Long.class, fund, member, date);
        if (remaining < 0) throw new Problem(409, "UNBALANCED", "Advance balance does not reconcile.");
        if (remaining == 0) return allocations;

        var dues = db.query("""
            SELECT id,type,amount-paid_amount-waived_amount FROM charges
            WHERE fund_id=? AND membership_id=? AND charge_date<=? AND status<>'SETTLED'
                AND type IN ('PENALTY','INTEREST','CONTRIBUTION')
            ORDER BY CASE type WHEN 'PENALTY' THEN 0 WHEN 'INTEREST' THEN 1 ELSE 2 END, charge_date,id
            """, (rs, i) -> new Due(rs.getObject(1, UUID.class), Kind.valueOf(rs.getString(2)), rs.getLong(3)),
            fund, member, date);

        for (var due : dues) {
            if (remaining == 0) break;
            long amount = Math.min(remaining, due.amount());
            allocations.computeIfAbsent(due.kind(), ignored -> new ArrayList<>())
                .add(new Application(due.id(), amount));
            remaining -= amount;
        }
        return allocations;
    }

    private long distribute(UUID fund, UUID receipt, long amount, Set<UUID> roster) {
        long share = amount / roster.size();
        if (share > 0) {
            db.batchUpdate("""
                INSERT INTO income_shares(fund_id,ledger_entry_id,membership_id,amount)
                VALUES (?,?,?,?)
                """, roster, 100, (statement, member) -> {
                    statement.setObject(1, fund);
                    statement.setObject(2, receipt);
                    statement.setObject(3, member);
                    statement.setLong(4, share);
                });
        }
        return amount % roster.size();
    }

    private UUID journal(UUID fund, UUID run, UUID member, LocalDate date, String type, String direction, long amount) {
        return db.queryForObject("""
            INSERT INTO ledger_entries (fund_id,operation_id,entry_type,direction,amount,membership_id,
                                        source_type,source_id,effective_date)
            VALUES (?,?,?,?,?,?,'DAILY_JOB',?,?) RETURNING id
            """, UUID.class, fund, run, type, direction, amount, member, run, date);
    }
}
