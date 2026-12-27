package dev.apna.financial;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class LedgerBalance {
    private LedgerBalance() {}

    static boolean reconciles(JdbcTemplate db, UUID fund) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT a.cash::numeric + a.outstanding_principal = a.opening_net::numeric +
                (SELECT coalesce(sum(CASE WHEN l.direction='IN' THEN l.amount ELSE -l.amount END),0)
                 FROM ledger_entries l WHERE l.fund_id=a.fund_id AND NOT l.is_opening)
              AND NOT EXISTS (SELECT FROM ledger_entries l WHERE l.fund_id=a.fund_id AND NOT l.is_opening
                  AND NOT ((l.entry_type IN ('CONTRIBUTION','ADVANCE_IN') AND l.direction='IN')
                        OR (l.entry_type IN ('INTEREST','PENALTY') AND l.direction='IN' AND l.source_type IN ('DAILY_JOB','PAYMENT'))
                        OR (l.entry_type='ADVANCE_USED' AND l.direction='OUT' AND l.source_type='DAILY_JOB')
                        OR (l.entry_type='REVERSAL' AND l.direction='OUT' AND l.source_type='PAYMENT_REVERSAL'
                            AND EXISTS (SELECT 1 FROM ledger_entries original
                                JOIN payment_reversals r ON r.fund_id=original.fund_id AND r.payment_id=original.source_id
                                WHERE (original.fund_id,original.id)=(l.fund_id,l.reverses_id)
                                    AND original.source_type='PAYMENT' AND original.direction='IN'
                                    AND original.amount=l.amount AND original.membership_id=l.membership_id
                                    AND r.id=l.source_id AND r.posting_operation_id=l.operation_id
                                    AND r.effective_date=l.effective_date))))
            FROM fund_accounts a WHERE a.fund_id=?
            """, Boolean.class, fund));
    }
}
