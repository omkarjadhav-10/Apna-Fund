package dev.apna.financial;

import static dev.apna.financial.SetupFields.*;
import static java.lang.Math.addExact;
import static java.lang.Math.subtractExact;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.*;

record OpeningEntry(UUID batch, long version, long roster, LocalDate cutoff, LocalDate earliestJoin,
                    long cash, long principal, long income, long expenses, long residual, long net,
                    Map<UUID, JsonNode> members) {

    static OpeningEntry parse(JsonNode body, LocalDate today) {
        if (body.size() != 9 || !body.path("members").isArray() || body.get("members").isEmpty())
            throw invalid();
        UUID batch = uuid(body.path("openingBatchId").textValue());
        number(body, "batchVersion", 1, Long.MAX_VALUE - 1);
        number(body, "rosterVersion", 1, Long.MAX_VALUE);
        LocalDate cutoff = date(body.path("cutoff"));
        if (cutoff.isAfter(today)) throw invalid();
        long cash = money(body.path("cashPaise"));
        long income = money(body.path("incomePaise"));
        long expenses = money(body.path("expensesPaise"));
        long residual = signed(body.path("residualPaise"));
        long shares = residual, receipts = 0, principal = 0;
        LocalDate earliest = cutoff;
        var members = new LinkedHashMap<UUID, JsonNode>();
        var loans = new HashSet<UUID>();
        for (var row : body.get("members")) {
            UUID membership = uuid(row.path("membershipId").textValue());
            if (row.size() != 7 || !row.path("loans").isArray() || members.put(membership, row) != null)
                throw invalid();
            LocalDate joined = date(row.path("joinedOn"));
            if (joined.isAfter(cutoff)) throw invalid();
            if (joined.isBefore(earliest)) earliest = joined;
            shares = addExact(shares, signed(row.path("incomeSharePaise")));
            receipts = addExact(receipts, money(row.path("contributionsPaise")));
            receipts = addExact(receipts, money(row.path("advancePaise")));
            money(row.path("unpaidDuesPaise")); // Unpaid dues are not receipts.
            for (var loan : row.get("loans")) {
                if (loan.size() != 4 || !loans.add(uuid(loan.path("loanId").textValue()))
                        || date(loan.path("dueDate")).isBefore(joined)) throw invalid();
                number(loan, "interestRateBps", 0, Integer.MAX_VALUE);
                long outstanding = money(loan.path("outstandingPaise"));
                if (outstanding == 0) throw invalid();
                principal = addExact(principal, outstanding);
            }
        }
        // Shares explain net income. Counting them again would inflate opening assets.
        long net = addExact(receipts, income - expenses);
        if (shares != income - expenses || net < 0) throw invalid();
        addExact(cash, principal);
        return new OpeningEntry(batch, body.get("batchVersion").longValue(), body.get("rosterVersion").longValue(),
            cutoff, earliest, cash, principal, income, expenses, residual, net, members);
    }

    long difference() {
        return subtractExact(addExact(cash, principal), net);
    }

    private static long signed(JsonNode value) {
        if (!value.isTextual() || !value.textValue().matches("0|-?[1-9][0-9]{0,18}")) throw invalid();
        return Long.parseLong(value.textValue());
    }

    private static LocalDate date(JsonNode value) {
        if (!value.isTextual() || !value.textValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
        var parsed = LocalDate.parse(value.textValue());
        if (parsed.getYear() < 1) throw invalid();
        return parsed;
    }
}
