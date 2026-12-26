package dev.apna.financial;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.HashSet;
import java.util.Set;
import org.springframework.transaction.annotation.Isolation;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class BootstrapService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Clock clock;

    BootstrapService(JdbcTemplate db, ObjectMapper json, Clock clock) {
        this.db = db;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public JsonNode bootstrap(UUID fund, UUID actor, UUID key, JsonNode body, FundAccess.Snapshot admin) {
        // A missing account cannot be locked. The unique insert waits for a concurrent creator.
        int inserted = db.update("INSERT INTO fund_accounts(fund_id) VALUES (?) ON CONFLICT (fund_id) DO NOTHING", fund);
        UUID account = lock(fund);
        var intent = new Intent(fund, actor, key, "BootstrapFinancial", digest(body));
        var replay = replay(intent);
        if (replay != null) return replay;
        if (inserted == 0) throw conflict("ALREADY_BOOTSTRAPPED");
        if (admin.rosterVersion() != body.get("rosterVersion").longValue()) throw conflict("STALE_VERSION");

        UUID batch = UUID.randomUUID();
        db.update("""
            INSERT INTO opening_batches(fund_id, id, start_date, roster_version)
            VALUES (?, ?, ?, ?)
            """, fund, batch, LocalDate.parse(body.get("startDate").asText()), admin.rosterVersion());
        var rules = body.get("rules");
        var cap = rules.get("monthlyPenaltyCapPaise");
        int version = 0;
        for (var period : body.get("contributionPeriods")) {
            db.update("""
                INSERT INTO fund_rules(fund_id, version, effective_from, contribution, interest_rate_bps,
                    loan_limit, max_loan_months, deadline_day, grace_days, penalty_per_day, penalty_monthly_cap)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, fund, ++version, YearMonth.parse(period.get("fromMonth").asText()).atDay(1),
                period.get("monthlyContributionPaise").asLong(), rules.get("interestRateBps").intValue(),
                rules.get("loanLimitPaise").asLong(), rules.get("maxLoanMonths").intValue(),
                rules.get("deadlineDay").intValue(), rules.get("graceDays").intValue(),
                rules.get("dailyPenaltyPaise").asLong(), cap.isNull() ? null : cap.asLong());
        }
        var result = json.createObjectNode().put("fundId", fund.toString()).put("accountId", account.toString())
            .put("openingBatchId", batch.toString()).put("batchVersion", 1)
            .put("cashPaise", "0").put("outstandingPrincipalPaise", "0");
        completeOperation(intent, 201, result);
        return result;
    }

    private record Batch(long version, long roster, LocalDate cutoff, long cash, long principal, long net,
                         LocalDate start, long residual, UUID sealId) {
        void requireOpen() {
            if (sealId != null) throw conflict("ALREADY_SEALED");
        }

        void requireCurrent(JsonNode body, FundAccess.Snapshot member) {
            if (version != body.get("batchVersion").longValue() || roster != member.rosterVersion()
                    || roster != body.get("rosterVersion").longValue()) throw conflict("STALE_VERSION");
            if (net - cash != principal) throw conflict("UNBALANCED");
        }
    }

    private Batch current(UUID fund, UUID batch) {
        var rows = db.query("""
            SELECT version, roster_version, cutoff, cash, principal, declared_net, start_date, residual,
                (SELECT id FROM opening_seals WHERE fund_id=b.fund_id)
            FROM opening_batches b WHERE fund_id=? AND id=?
            """, (rs, i) -> new Batch(rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class),
                rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getObject(7, LocalDate.class),
                rs.getLong(8), rs.getObject(9, UUID.class)), fund, batch);
        if (rows.isEmpty()) throw Problem.missing();
        return rows.getFirst();
    }

    private ObjectNode target(UUID batch, long version, long roster) {
        return json.createObjectNode().put("openingBatchId", batch.toString())
            .put("batchVersion", version).put("rosterVersion", roster);
    }

    @Transactional
    public JsonNode enter(UUID fund, UUID actor, UUID key, JsonNode body, FundAccess.Snapshot admin, OpeningEntry entry) {
        lock(fund);
        var intent = new Intent(fund, actor, key, "EnterOpening", digest(body));
        var replay = replay(intent);
        if (replay != null) return replay;
        UUID batch = entry.batch();
        var b = current(fund, batch);
        b.requireOpen();
        if (b.version() != entry.version() || entry.roster() != admin.rosterVersion()
                || entry.roster() < b.roster()) throw conflict("STALE_VERSION");
        if (entry.earliestJoin().isBefore(b.start()) || !entry.members().keySet().equals(admin.effectiveRoster()))
            throw SetupFields.invalid();

        long version = b.version() + 1;
        var result = target(batch, version, entry.roster())
            .put("outstandingPrincipalPaise", Long.toString(entry.principal()))
            .put("declaredNetPaise", Long.toString(entry.net()))
            .put("differencePaise", Long.toString(entry.difference()));
        UUID operation = completeOperation(intent, 200, result);
        db.update("""
            INSERT INTO opening_revisions(fund_id,batch_id,version,roster_version,operation_id,
                cutoff,cash,income,expenses,residual) VALUES (?,?,?,?,?,?,?,?,?,?)
            """, fund, batch, version, entry.roster(), operation, entry.cutoff(), entry.cash(),
            entry.income(), entry.expenses(), entry.residual());
        db.batchUpdate("""
            INSERT INTO opening_members(fund_id,batch_id,batch_version,membership_id,figures)
            VALUES (?,?,?,?,?::jsonb)
            """, entry.members().entrySet(), 100, (ps, row) -> {
                ps.setObject(1, fund);
                ps.setObject(2, batch);
                ps.setLong(3, version);
                ps.setObject(4, row.getKey());
                ps.setString(5, row.getValue().toString());
            });
        db.update("DELETE FROM opening_confirmations WHERE fund_id=? AND batch_id=?", fund, batch);
        db.update("""
            UPDATE opening_batches SET version=?, roster_version=?, cutoff=?, cash=?, principal=?,
                declared_net=?, residual=? WHERE fund_id=? AND id=?
            """, version, entry.roster(), entry.cutoff(), entry.cash(), entry.principal(), entry.net(),
            entry.residual(), fund, batch);
        return result;
    }

    public JsonNode review(UUID fund, UUID batch, FundAccess.Snapshot member) {
        // One statement reads a consistent revision and only the caller's row.
        var rows = db.query("""
            SELECT b.version, b.roster_version, b.cutoff, m.figures, c.membership_id IS NOT NULL
            FROM opening_batches b JOIN opening_members m
              ON (m.fund_id,m.batch_id,m.batch_version)=(b.fund_id,b.id,b.version)
            LEFT JOIN opening_confirmations c
              ON (c.fund_id,c.batch_id,c.batch_version,c.membership_id)
               = (m.fund_id,m.batch_id,m.batch_version,m.membership_id)
            WHERE b.fund_id=? AND b.id=? AND m.membership_id=?
            """, (rs, i) -> {
                if (rs.getLong(2) != member.rosterVersion()) throw conflict("STALE_VERSION");
                var result = target(batch, rs.getLong(1), rs.getLong(2))
                    .put("cutoff", rs.getString(3)).put("confirmed", rs.getBoolean(5));
                result.set("member", parseStored(rs.getString(4)));
                return result;
            }, fund, batch, member.membershipId());
        if (rows.isEmpty()) throw Problem.missing();
        return rows.getFirst();
    }

    @Transactional
    public JsonNode confirm(UUID fund, UUID batch, UUID actor, UUID key, JsonNode body, FundAccess.Snapshot member) {
        lock(fund);
        UUID membership = member.membershipId();
        var intent = new Intent(fund, actor, key, "ConfirmOpening/" + batch + "/" + membership, digest(body));
        var replay = replay(intent);
        if (replay != null) return replay;
        var b = current(fund, batch);
        b.requireOpen();
        b.requireCurrent(body, member);
        var mine = review(fund, batch, member);
        if (mine.get("confirmed").booleanValue()) throw conflict("ALREADY_CONFIRMED");
        db.update("""
            INSERT INTO opening_confirmations(fund_id,batch_id,batch_version,roster_version,membership_id)
            VALUES (?,?,?,?,?)
            """, fund, batch, b.version(), b.roster(), membership);
        var result = target(batch, b.version(), b.roster())
            .put("membershipId", membership.toString()).put("confirmed", true);
        completeOperation(intent, 200, result);
        return result;
    }

    @Transactional
    public JsonNode seal(UUID fund, UUID batch, UUID actor, UUID key, JsonNode body, FundAccess.Snapshot admin) {
        lock(fund);
        var intent = new Intent(fund, actor, key, "SealOpening/" + batch, digest(body));
        var replay = replay(intent);
        if (replay != null) return replay;
        var b = current(fund, batch);
        b.requireOpen();
        b.requireCurrent(body, admin);
        if (b.cutoff() == null) throw conflict("CONFIRMATIONS_PENDING");
        var reviewed = reviewedRoster(fund, batch, b);
        if (!admin.effectiveRoster().equals(reviewed)) throw conflict("STALE_VERSION");

        UUID seal = UUID.randomUUID();
        int changed = db.update("""
            UPDATE fund_accounts SET opening_net=?, cash=?, outstanding_principal=?, residual=?, version=version+1
            WHERE fund_id=? AND version=0 AND opening_net=0 AND cash=0 AND outstanding_principal=0
                AND reserved=0 AND waiting_exits=0 AND residual=0
                AND NOT EXISTS (SELECT FROM ledger_entries WHERE fund_id=?)
            """, b.net(), b.cash(), b.principal(), b.residual(), fund, fund);
        if (changed != 1) throw conflict("UNBALANCED");
        db.update("""
            INSERT INTO opening_seals(fund_id, id, batch_id, batch_version, roster_version, cutoff, sealed_at, opening_net)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """, fund, seal, batch, b.version(), b.roster(), b.cutoff(), clock.instant().atOffset(ZoneOffset.UTC), b.net());
        var result = receipt(fund, seal);
        UUID operation = completeOperation(intent, 200, result);
        if (b.net() > 0) {
            db.update("""
                INSERT INTO ledger_entries(fund_id, operation_id, entry_type, direction, amount,
                    source_type, source_id, effective_date, is_opening)
                VALUES (?, ?, 'OPENING', 'IN', ?, 'OPENING_BATCH', ?, ?, true)
                """, fund, operation, b.net(), batch, b.cutoff());
        }
        return result;
    }

    // Rebuild the opening from the immutable revision. A balanced projection by itself
    // does not establish that the figures are the ones the members confirmed.
    private Set<UUID> reviewedRoster(UUID fund, UUID batch, Batch b) {
        var revisions = db.query("""
            SELECT cutoff, cash, income, expenses, residual
            FROM opening_revisions WHERE fund_id=? AND batch_id=? AND version=? AND roster_version=?
            """, (rs, i) -> target(batch, b.version() - 1, b.roster())
                .put("cutoff", rs.getString(1)).put("cashPaise", rs.getString(2))
                .put("incomePaise", rs.getString(3)).put("expensesPaise", rs.getString(4))
                .put("residualPaise", rs.getString(5)), fund, batch, b.version(), b.roster());
        if (revisions.isEmpty()) throw conflict("UNBALANCED");
        var entry = revisions.getFirst();
        var members = entry.putArray("members");
        db.query("""
            SELECT figures FROM opening_members
            WHERE fund_id=? AND batch_id=? AND batch_version=?
            """, rs -> { members.add(parseStored(rs.getString(1))); }, fund, batch, b.version());
        OpeningEntry reviewed;
        try {
            reviewed = OpeningEntry.parse(entry, LocalDate.now(clock));
        } catch (Problem | IllegalArgumentException | DateTimeException | ArithmeticException invalid) {
            throw conflict("UNBALANCED");
        }
        if (!reviewed.cutoff().equals(b.cutoff()) || reviewed.earliestJoin().isBefore(b.start())
                || reviewed.cash() != b.cash() || reviewed.principal() != b.principal()
                || reviewed.residual() != b.residual() || reviewed.net() != b.net()
                || reviewed.difference() != 0) throw conflict("UNBALANCED");

        if (!reviewed.members().keySet().equals(confirmations(fund, batch, b)))
            throw conflict("CONFIRMATIONS_PENDING");
        return reviewed.members().keySet();
    }

    private Set<UUID> confirmations(UUID fund, UUID batch, Batch b) {
        return new HashSet<>(db.queryForList("""
            SELECT membership_id FROM opening_confirmations
            WHERE fund_id=? AND batch_id=? AND batch_version=? AND roster_version=?
            """, UUID.class, fund, batch, b.version(), b.roster()));
    }

    // Recover after a lost response without requiring the client to remember a batch or seal ID.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public JsonNode progress(UUID fund, FundAccess.Snapshot admin) {
        var ids = db.queryForList("SELECT id FROM opening_batches WHERE fund_id=?", UUID.class, fund);
        if (ids.isEmpty()) throw Problem.missing();
        UUID batch = ids.getFirst();
        var b = current(fund, batch);
        var confirmed = confirmations(fund, batch, b);
        var roster = admin.effectiveRoster();
        long difference = Math.subtractExact(Math.addExact(b.cash(), b.principal()), b.net());
        String status;
        if (b.roster() != admin.rosterVersion() || !roster.containsAll(confirmed)) {
            status = "STALE_ROSTER";
        } else if (b.sealId() != null) {
            if (!confirmed.equals(roster)) throw conflict("CONFIRMATIONS_PENDING");
            verify(fund, b.sealId(), new ExpectedOpening(batch, b.version(), b.roster()));
            status = "SEALED";
        } else if (b.cutoff() == null) {
            status = "DRAFT";
        } else if (difference != 0) {
            status = "UNBALANCED";
        } else if (!confirmed.equals(roster)) {
            status = "CONFIRMATIONS_PENDING";
        } else {
            if (!reviewedRoster(fund, batch, b).equals(roster)) throw conflict("STALE_VERSION");
            status = "READY_TO_SEAL";
        }
        var result = target(batch, b.version(), b.roster()).put("fundId", fund.toString())
            .put("currentRosterVersion", admin.rosterVersion()).put("status", status)
            .put("differencePaise", Long.toString(difference))
            .put("confirmedCount", confirmed.size()).put("requiredCount", roster.size());
        if ("SEALED".equals(status)) result.put("sealId", b.sealId().toString());
        else result.putNull("sealId");
        return result;
    }

    record ExpectedOpening(UUID batch, long version, long roster) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public JsonNode verify(UUID fund, UUID seal, ExpectedOpening expected) {
        var result = receipt(fund, seal);
        UUID batch = UUID.fromString(result.get("openingBatchId").asText());
        var actual = new ExpectedOpening(batch, result.get("batchVersion").longValue(),
            result.get("rosterVersion").longValue());
        if (expected != null && !expected.equals(actual)) throw conflict("STALE_VERSION");

        var b = current(fund, batch);
        if (b.version() != actual.version() || b.roster() != actual.roster()) throw conflict("STALE_VERSION");
        if (b.cutoff() == null || !result.get("cutoff").asText().equals(b.cutoff().toString())
                || !Long.toString(b.net()).equals(result.get("openingNetPaise").asText()))
            throw conflict("UNBALANCED");
        reviewedRoster(fund, batch, b);
        // Live payments change cash. Only the historical baseline and its original
        // journal posting belong in this check. A zero opening has no journal row.
        boolean posted = db.queryForObject("""
            SELECT EXISTS (
                SELECT FROM operations o JOIN fund_accounts a ON a.fund_id=o.fund_id
                WHERE o.fund_id=? AND o.route=? AND o.transition_status='COMPLETED'
                    AND o.response_status=200 AND o.response=?::jsonb AND a.opening_net=?
                    AND (SELECT count(*) FROM ledger_entries l
                         WHERE l.fund_id=o.fund_id AND l.is_opening) = CASE WHEN a.opening_net=0 THEN 0 ELSE 1 END
                    AND (a.opening_net=0 OR EXISTS (
                        SELECT FROM ledger_entries l WHERE l.fund_id=o.fund_id AND l.is_opening
                            AND l.operation_id=o.id AND l.source_type='OPENING_BATCH' AND l.source_id=?
                            AND l.direction='IN' AND l.amount=a.opening_net AND l.effective_date=?
                    ))
            )
            """, Boolean.class, fund, "SealOpening/" + batch, result.toString(), b.net(), batch, b.cutoff());
        if (!posted) throw conflict("UNBALANCED");
        return result;
    }

    private JsonNode receipt(UUID fund, UUID seal) {
        var receipts = db.query("""
            SELECT batch_id, batch_version, roster_version, cutoff, sealed_at, opening_net
            FROM opening_seals WHERE fund_id=? AND id=?
            """, (rs, i) -> json.createObjectNode().put("fundId", fund.toString())
                .put("openingBatchId", rs.getString(1)).put("batchVersion", rs.getLong(2))
                .put("rosterVersion", rs.getLong(3)).put("cutoff", rs.getString(4))
                .put("sealedAt", rs.getTimestamp(5).toInstant().toString())
                .put("openingNetPaise", rs.getString(6)).put("sealId", seal.toString()), fund, seal);
        if (receipts.isEmpty()) throw Problem.missing();
        return receipts.getFirst();
    }

    private UUID lock(UUID fund) {
        var ids = db.queryForList("SELECT id FROM fund_accounts WHERE fund_id=? FOR UPDATE", UUID.class, fund);
        if (ids.isEmpty()) throw Problem.missing();
        return ids.getFirst();
    }

    private record Intent(UUID fund, UUID actor, UUID key, String route, String digest) {}

    private String digest(JsonNode body) {
        return db.queryForObject("SELECT encode(sha256(convert_to(?::jsonb::text,'UTF8')), 'hex')",
            String.class, body.toString());
    }

    private JsonNode replay(Intent intent) {
        var rows = db.query("""
            SELECT actor_id, route, request_digest, transition_status, response
            FROM operations WHERE fund_id=? AND idempotency_key=?
            """, (rs, i) -> {
                if (!intent.actor().equals(rs.getObject(1)) || !intent.route().equals(rs.getString(2))
                        || !intent.digest().equals(rs.getString(3)) || !"COMPLETED".equals(rs.getString(4)))
                    throw conflict("KEY_CONFLICT");
                return parseStored(rs.getString(5));
            }, intent.fund(), intent.key());
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private JsonNode parseStored(String value) {
        try {
            return json.readTree(value);
        } catch (JsonProcessingException e) {
            throw Problem.unavailable();
        }
    }

    private UUID completeOperation(Intent intent, int status, JsonNode result) {
        return db.queryForObject("""
            INSERT INTO operations(fund_id, actor_id, route, request_digest, idempotency_key,
                                   transition_status, response_status, response)
            VALUES (?, ?, ?, ?, ?, 'COMPLETED', ?, ?::jsonb) RETURNING id
            """, UUID.class, intent.fund(), intent.actor(), intent.route(), intent.digest(),
            intent.key(), status, result.toString());
    }

    private static Problem conflict(String code) {
        return new Problem(409, code, "Refresh the opening check.");
    }
}
