package dev.apna.financial;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class CatchUpQuotes {
    record Period(String fromMonth, String throughMonth, long months,
                  String monthlyContributionPaise, String subtotalPaise) {}

    record Quote(UUID fundId, UUID membershipId, LocalDate asOf, LocalDate joinedOn,
                 String fromMonth, String throughMonth, String totalPaise, List<Period> periods) {}

    private record History(LocalDate startDate, boolean sealed, Integer version,
                           LocalDate effectiveFrom, long contribution) {}

    private final JdbcTemplate db;

    CatchUpQuotes(JdbcTemplate db) {
        this.db = db;
    }

    Quote quote(UUID fund, FundAccess.CatchUpMembership member, LocalDate asOf) {
        YearMonth through = YearMonth.from(asOf);
        // A single statement bounds the history and reads it together with the opening.
        var rules = db.query("""
            SELECT b.start_date, s.id IS NOT NULL AS sealed, r.version, r.effective_from, r.contribution
            FROM opening_batches b
            LEFT JOIN opening_seals s ON (s.fund_id,s.batch_id,s.batch_version,s.roster_version)
                                        =(b.fund_id,b.id,b.version,b.roster_version)
            LEFT JOIN fund_rules r ON r.fund_id=b.fund_id AND r.effective_from<=?
            WHERE b.fund_id=? ORDER BY r.effective_from
            """, (rs, i) -> new History(rs.getObject(1, LocalDate.class), rs.getBoolean(2),
                rs.getObject(3, Integer.class), rs.getObject(4, LocalDate.class), rs.getLong(5)),
            through.atDay(1), fund);

        if (rules.isEmpty()) throw incompleteHistory();
        var first = rules.getFirst();
        if (!first.sealed()) throw Problem.missing();
        if (member.joinedOn().isBefore(first.startDate())) throw incompleteHistory();
        YearMonth start = YearMonth.from(first.startDate());
        if (!start.atDay(1).equals(first.effectiveFrom())) throw incompleteHistory();

        List<Period> periods = new ArrayList<>();
        BigInteger total = BigInteger.ZERO;
        for (int index = 0; index < rules.size(); index++) {
            var rule = rules.get(index);
            if (rule.version() != index + 1 || rule.contribution() <= 0) throw incompleteHistory();
            YearMonth from = YearMonth.from(rule.effectiveFrom());
            YearMonth until = index + 1 < rules.size()
                ? YearMonth.from(rules.get(index + 1).effectiveFrom()) : through.plusMonths(1);
            long months = ChronoUnit.MONTHS.between(from, until);
            BigInteger subtotal = BigInteger.valueOf(rule.contribution()).multiply(BigInteger.valueOf(months));
            periods.add(new Period(from.toString(), until.minusMonths(1).toString(), months,
                Long.toString(rule.contribution()), subtotal.toString()));
            total = total.add(subtotal);
        }
        return new Quote(fund, member.membershipId(), asOf, member.joinedOn(), start.toString(), through.toString(),
            total.toString(), List.copyOf(periods));
    }

    private static Problem incompleteHistory() {
        return new Problem(409, "RULE_HISTORY_INCOMPLETE", "Catch-up requires a complete contribution history.");
    }
}
