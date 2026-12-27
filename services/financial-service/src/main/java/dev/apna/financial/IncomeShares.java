package dev.apna.financial;

import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class IncomeShares {
    private IncomeShares() {}

    static long distribute(JdbcTemplate db, UUID fund, UUID receipt, long amount, Set<UUID> roster) {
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
}
