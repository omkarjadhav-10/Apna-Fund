package dev.apna.financial;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.HashSet;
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

    private record Batch(long version, long roster, LocalDate cutoff, long cash, long principal, long net) {}

    @Transactional
    public JsonNode seal(UUID fund, UUID batch, UUID actor, UUID key, JsonNode body, FundAccess.Snapshot admin) {
        lock(fund);
        var intent = new Intent(fund, actor, key, "SealOpening/" + batch, digest(body));
        var replay = replay(intent);
        if (replay != null) return replay;
        var rows = db.query("""
            SELECT version, roster_version, cutoff, cash, principal, declared_net
            FROM opening_batches WHERE fund_id=? AND id=?
            """, (rs, i) -> new Batch(rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class),
                rs.getLong(4), rs.getLong(5), rs.getLong(6)), fund, batch);
        if (rows.isEmpty()) throw Problem.missing();
        var b = rows.getFirst();
        if (db.queryForObject("SELECT EXISTS (SELECT FROM opening_seals WHERE fund_id=?)", Boolean.class, fund))
            throw conflict("ALREADY_SEALED");
        if (b.version() != body.get("batchVersion").longValue() || b.roster() != admin.rosterVersion()
                || b.roster() != body.get("rosterVersion").longValue()) throw conflict("STALE_VERSION");
        if (b.net() - b.cash() != b.principal()) throw conflict("UNBALANCED");
        var confirmed = db.queryForList("""
            SELECT membership_id FROM opening_confirmations
            WHERE fund_id=? AND batch_id=? AND batch_version=? AND roster_version=?
            """, UUID.class, fund, batch, b.version(), b.roster());
        if (b.cutoff() == null || b.cutoff().isAfter(LocalDate.now(clock))
                || !admin.effectiveRoster().equals(new HashSet<>(confirmed)))
            throw conflict("CONFIRMATIONS_PENDING");

        UUID seal = UUID.randomUUID();
        int changed = db.update("""
            UPDATE fund_accounts SET opening_net=?, cash=?, outstanding_principal=?, version=version+1
            WHERE fund_id=? AND version=0 AND opening_net=0 AND cash=0 AND outstanding_principal=0
                AND reserved=0 AND waiting_exits=0 AND residual=0
                AND NOT EXISTS (SELECT FROM ledger_entries WHERE fund_id=?)
            """, b.net(), b.cash(), b.principal(), fund, fund);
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

    JsonNode receipt(UUID fund, UUID seal) {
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
                try {
                    return json.readTree(rs.getString(5));
                } catch (JsonProcessingException e) {
                    throw Problem.unavailable();
                }
            }, intent.fund(), intent.key());
        return rows.isEmpty() ? null : rows.getFirst();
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
