package dev.apna.financial;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ChargeWaivers {
    record Receipt(UUID id, UUID chargeId, String amountPaise, String waivedPaise, String remainingPaise,
                   String status, String reason, LocalDate waivedOn) {}

    record Waiver(UUID id, String amountPaise, String reason, LocalDate waivedOn) {}

    record Charge(UUID id, UUID membershipId, String type, LocalDate chargeDate, String amountPaise,
                  String paidPaise, String waivedPaise, String remainingPaise, String status, List<Waiver> waivers) {}

    private record Target(UUID membership, String type, LocalDate date, long remaining, long waived) {}

    private final JdbcTemplate db;

    ChargeWaivers(JdbcTemplate db) {
        this.db = db;
    }

    UUID member(UUID fund, UUID charge) {
        return target(fund, charge).membership();
    }

    private Target target(UUID fund, UUID charge) {
        return db.query("""
            SELECT membership_id,type,charge_date,amount-paid_amount-waived_amount,waived_amount
            FROM charges WHERE fund_id=? AND id=?
            """, (rs, i) -> new Target(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class),
                rs.getLong(4), rs.getLong(5)), fund, charge).stream().findFirst().orElseThrow(Problem::missing);
    }

    @Transactional
    public Receipt waive(UUID fund, UUID charge, UUID member, UUID actor, FundAccess.Snapshot approver,
                         UUID key, Long requestedPaise, String reason, OffsetDateTime approvalTime) {
        if (db.queryForList("SELECT id FROM fund_accounts WHERE fund_id=? FOR UPDATE", UUID.class, fund).isEmpty())
            throw Problem.missing();
        var target = target(fund, charge);
        if (!member.equals(target.membership())) throw Problem.missing();
        String fingerprint = db.queryForObject("""
            SELECT encode(sha256(convert_to(jsonb_build_array(?::uuid,?::bigint,?::text)::text,'UTF8')), 'hex')
            """, String.class, charge, requestedPaise, reason);

        var prior = db.query("""
            SELECT actor_id,route,request_digest,transition_status,response_status,id,
                   response->>'chargeId',response->>'amountPaise',response->>'waivedPaise',
                   response->>'remainingPaise',response->>'status',response->>'reason',response->>'waivedOn'
            FROM operations WHERE fund_id=? AND idempotency_key=?
            """, (rs, i) -> {
                if (!actor.equals(rs.getObject(1, UUID.class)) || !"WaiveCharge".equals(rs.getString(2))
                        || !fingerprint.equals(rs.getString(3))) throw conflict("KEY_CONFLICT");
                if (!"COMPLETED".equals(rs.getString(4)) || rs.getInt(5) != 200) throw conflict("OPERATION_CONFLICT");
                return new Receipt(rs.getObject(6, UUID.class), UUID.fromString(rs.getString(7)), rs.getString(8),
                    rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12),
                    LocalDate.parse(rs.getString(13)));
            }, fund, key);
        if (!prior.isEmpty()) return prior.getFirst();

        LocalDate date = approvalTime.toLocalDate();
        if (!"PENALTY".equals(target.type()) || target.date().isAfter(date) || target.remaining() <= 0)
            throw conflict("CHARGE_NOT_WAIVABLE");
        long amount = requestedPaise == null ? target.remaining() : requestedPaise;
        if (amount <= 0 || amount > target.remaining()) throw conflict("WAIVER_EXCEEDS_DUE");

        UUID id = UUID.randomUUID();
        long waived = target.waived() + amount;
        long remaining = target.remaining() - amount;
        var receipt = new Receipt(id, charge, Long.toString(amount), Long.toString(waived), Long.toString(remaining),
            remaining == 0 ? "SETTLED" : "PARTIAL", reason, date);
        db.update("""
            INSERT INTO operations(id,fund_id,actor_id,route,request_digest,idempotency_key,
                                   transition_status,response_status,response)
            VALUES (?,?,?,'WaiveCharge',?,?,'COMPLETED',200,
                    jsonb_build_object('chargeId',?::uuid,'amountPaise',?::text,'waivedPaise',?::text,
                                       'remainingPaise',?::text,'status',?::text,'reason',?::text,'waivedOn',?::date))
            """, id, fund, actor, fingerprint, key, charge, receipt.amountPaise(), receipt.waivedPaise(),
            receipt.remainingPaise(), receipt.status(), reason, date);
        db.update("""
            INSERT INTO waivers(id,fund_id,charge_id,amount,reason,approved_by_membership_id,
                                approved_role,business_date,recorded_at)
            VALUES (?,?,?,?,?,?,?,?,?)
            """, id, fund, charge, amount, reason, approver.membershipId(), approver.role(), date, approvalTime);
        db.update("UPDATE charges SET waived_amount=waived_amount+? WHERE fund_id=? AND id=?", amount, fund, charge);
        if (!LedgerBalance.reconciles(db, fund)) throw conflict("UNBALANCED");
        return receipt;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PaymentQueries.Items<Charge> list(UUID fund, YearMonth month) {
        LocalDate start = month.atDay(1);
        var history = new HashMap<UUID, List<Waiver>>();
        db.query("""
            SELECT w.charge_id,w.id,w.amount,w.reason,w.business_date
            FROM waivers w JOIN charges c ON (c.fund_id,c.id)=(w.fund_id,w.charge_id)
            WHERE w.fund_id=? AND c.cycle_month=?
            ORDER BY w.recorded_at, w.id
            """, rs -> {
                UUID id = rs.getObject(1, UUID.class);
                history.computeIfAbsent(id, ignored -> new ArrayList<>())
                    .add(new Waiver(rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class)));
            }, fund, start);
        var charges = db.query("""
            SELECT id,membership_id,type,charge_date,amount,paid_amount,waived_amount,
                   amount-paid_amount-waived_amount,status
            FROM charges WHERE fund_id=? AND cycle_month=?
            ORDER BY charge_date,id
            """, (rs, i) -> {
                UUID id = rs.getObject(1, UUID.class);
                return new Charge(id, rs.getObject(2, UUID.class), rs.getString(3),
                    rs.getObject(4, LocalDate.class), rs.getString(5), rs.getString(6), rs.getString(7),
                    rs.getString(8), rs.getString(9), List.copyOf(history.getOrDefault(id, List.of())));
            }, fund, start);
        return new PaymentQueries.Items<>(charges);
    }

    private static Problem conflict(String code) {
        return new Problem(409, code, switch (code) {
            case "KEY_CONFLICT" -> "Key already used with different input.";
            case "WAIVER_EXCEEDS_DUE" -> "The amount exceeds this penalty's unpaid balance.";
            case "CHARGE_NOT_WAIVABLE" -> "Only assessed unpaid penalties can be waived.";
            case "UNBALANCED" -> "Fund balances do not reconcile. No changes saved.";
            default -> "Refresh the charge before continuing.";
        });
    }
}
