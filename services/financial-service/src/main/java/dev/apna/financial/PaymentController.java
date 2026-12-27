package dev.apna.financial;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
class PaymentController {
    private final Clock clock;
    private final FundAccess access;
    private final Submissions submissions;

    private final PaymentQueries queries;
    private final Confirmations confirmations;

    PaymentController(Clock clock, FundAccess access, Submissions submissions,
                      PaymentQueries queries, Confirmations confirmations) {
        this.queries = queries;
        this.confirmations = confirmations;
        this.clock = clock;
        this.access = access;
        this.submissions = submissions;
    }

    @PostMapping("/api/v1/funds/{fundId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    Submissions.Result submit(@AuthenticationPrincipal Jwt principal, @PathVariable String fundId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        if (principal == null) throw new Problem(401, "UNAUTHORIZED", "Authentication required.");
        UUID actor = uuid(principal.getSubject());
        UUID fund = uuid(fundId);
        UUID operation = uuid(key);
        if ("CASH".equals(body.path("method").textValue()))
            return recordCash(principal, actor, fund, operation, body);
        String amount = body.path("amountPaise").textValue();
        String reference = body.path("upiRef").textValue();
        if (body.size() != 5 || !"UPI".equals(body.path("method").textValue())
                || !"DUES".equals(body.path("purpose").textValue())
                || amount == null || !amount.matches("[0-9]+")
                || reference == null || reference.isBlank() || !reference.equals(reference.strip())
                || reference.length() > 255 || reference.chars().anyMatch(Character::isISOControl)
                || !body.path("paidOn").isTextual()) throw Problem.invalid();
        LocalDate paidOn = LocalDate.parse(body.get("paidOn").textValue());
        long paise = Long.parseLong(amount);
        if (paise <= 0 || paidOn.isAfter(LocalDate.now(clock))) throw Problem.invalid();

        // Recheck even on replay. Never wait for Fund while holding a Financial lock.
        var payer = access.lookup(fund, principal, paidOn);
        return submissions.record(fund, actor, payer, operation, paise, reference, paidOn);
    }

    private Submissions.Result recordCash(Jwt principal, UUID actor, UUID fund, UUID key, JsonNode body) {
        if (!body.isObject() || body.size() != 5 || !"DUES".equals(body.path("purpose").textValue())
                || !body.path("paidOn").isTextual()
                || !body.get("paidOn").textValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw Problem.invalid();
        UUID payer = uuid(body.path("payerMembershipId").textValue());
        long amount = SetupFields.money(body.path("amountPaise"));
        LocalDate paidOn = LocalDate.parse(body.get("paidOn").textValue());
        var recordedAt = OffsetDateTime.now(clock);
        var today = recordedAt.toLocalDate();
        if (amount == 0 || paidOn.getYear() < 1 || paidOn.isAfter(today)) throw Problem.invalid();
        var recorder = access.lookup(fund, principal, today);
        if (!"ADMIN".equals(recorder.role()) && !"VICE_ADMIN".equals(recorder.role())) throw forbidden();
        var target = access.cashPayer(fund, payer, principal, today);
        if (!"ADMIN".equals(recorder.role()) && !target.offline()) throw forbidden();
        if (!today.equals(paidOn)) access.cashPayer(fund, payer, principal, paidOn);
        return submissions.recordCash(fund, actor, recorder, payer, key, amount, paidOn, recordedAt);
    }

    @PostMapping("/api/v1/funds/{fundId}/payments/{paymentId}/confirm")
    Submissions.Result confirm(@AuthenticationPrincipal Jwt principal, @PathVariable String fundId, @PathVariable String paymentId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        if (body != null && body.length > 0) throw Problem.invalid();
        UUID actor = uuid(principal.getSubject()), fund = uuid(fundId), operation = uuid(key);
        var today = LocalDate.now(clock);
        var reviewer = access.lookup(fund, principal, today);
        var payment = queries.payment(fund, uuid(paymentId));
        if (payment.cash()) {
            var payer = access.cashPayer(fund, payment.membership(), principal, today);
            if (!CashReviewRules.canDecide(payment, actor, reviewer, payer, clock.instant(), false))
                throw forbidden();
            var paid = today.equals(payment.paidOn()) ? payer
                : access.cashPayer(fund, payment.membership(), principal, payment.paidOn());
            return confirmations.confirmCash(fund, actor, operation, payment, paid.effectiveRoster());
        }
        if (!payment.canReview(actor, reviewer))
            throw new Problem(403, "FORBIDDEN", "Independent review required.");
        return confirmations.confirm(fund, actor, operation, payment);
    }

    @PostMapping("/api/v1/funds/{fundId}/payments/{paymentId}/dispute")
    Submissions.Result dispute(@AuthenticationPrincipal Jwt principal, @PathVariable String fundId,
            @PathVariable String paymentId, @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        String reason = body.path("reason").textValue();
        if (body.size() != 1 || reason == null || reason.isBlank() || reason.length() > 255
                || reason.chars().anyMatch(Character::isISOControl)) throw Problem.invalid();
        UUID actor = uuid(principal.getSubject()), fund = uuid(fundId), operation = uuid(key);
        var today = LocalDate.now(clock);
        var reviewer = access.lookup(fund, principal, today);
        var payment = queries.payment(fund, uuid(paymentId));
        if (!payment.cash()) throw Problem.missing();
        var payer = access.cashPayer(fund, payment.membership(), principal, today);
        if (!CashReviewRules.canDecide(payment, actor, reviewer, payer, clock.instant(), true))
            throw forbidden();
        return confirmations.disputeCash(fund, actor, operation, payment, reason.strip());
    }

    private static Problem forbidden() {
        return new Problem(403, "FORBIDDEN", "Independent cash recording or review authority required.");
    }

    @GetMapping("/api/v1/funds/{fundId}/payments")
    PaymentQueries.Items<Object> review(@AuthenticationPrincipal Jwt principal, @PathVariable String fundId) {
        UUID fund = uuid(fundId), actor = uuid(principal.getSubject());
        return queries.review(fund, actor, access.lookup(fund, principal, LocalDate.now(clock)));
    }

    @GetMapping("/api/v1/funds/{fundId}/dashboard")
    PaymentQueries.Dashboard dashboard(@AuthenticationPrincipal Jwt principal, @PathVariable String fundId) {
        UUID fund = uuid(fundId);
        var member = access.lookup(fund, principal, LocalDate.now(clock));
        return queries.dashboard(fund, member.membershipId());
    }

    @GetMapping("/api/v1/funds/{fundId}/ledger")
    PaymentQueries.Items<PaymentQueries.Entry> ledger(@AuthenticationPrincipal Jwt principal, @PathVariable String fundId) {
        UUID fund = uuid(fundId);
        access.lookup(fund, principal, LocalDate.now(clock));
        return queries.ledger(fund);
    }

    private static UUID uuid(String value) {
        if (value == null) throw Problem.invalid();
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) throw Problem.invalid();
        return id;
    }

    record Failure(String code, String message, UUID traceId) {}

    @ExceptionHandler(Problem.class)
    ResponseEntity<Failure> problem(Problem error) {
        return ResponseEntity.status(error.status)
            .body(new Failure(error.code, error.getMessage(), UUID.randomUUID()));
    }

    @ExceptionHandler({IllegalArgumentException.class, DateTimeParseException.class,
                     HttpMessageNotReadableException.class})
    ResponseEntity<Failure> invalid() {
        return problem(Problem.invalid());
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Failure> unavailable() {
        return problem(Problem.unavailable());
    }
}
