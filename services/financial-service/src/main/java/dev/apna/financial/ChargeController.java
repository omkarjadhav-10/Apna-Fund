package dev.apna.financial;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class ChargeController {
    private final ChargeWaivers waivers;
    private final FundAccess access;
    private final Clock clock;

    ChargeController(ChargeWaivers waivers, FundAccess access, Clock clock) {
        this.waivers = waivers;
        this.access = access;
        this.clock = clock;
    }

    @GetMapping("/api/v1/funds/{fundId}/charges")
    ResponseEntity<PaymentQueries.Items<ChargeWaivers.Charge>> list(@PathVariable String fundId,
            @RequestParam(value = "month", required = false) String month, @AuthenticationPrincipal Jwt principal) {
        UUID fund = SetupFields.uuid(fundId);
        if (month == null || !month.matches("[0-9]{4}-(0[1-9]|1[0-2])")) throw SetupFields.invalid();
        var cycle = YearMonth.parse(month);
        if (cycle.getYear() < 1) throw SetupFields.invalid();
        access.lookup(fund, principal, OffsetDateTime.now(clock).toLocalDate());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(waivers.list(fund, cycle));
    }

    @PostMapping("/api/v1/funds/{fundId}/charges/{chargeId}/waive")
    ResponseEntity<ChargeWaivers.Receipt> waive(@PathVariable String fundId, @PathVariable String chargeId,
            @AuthenticationPrincipal Jwt principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode body) {
        UUID fund = SetupFields.uuid(fundId), charge = SetupFields.uuid(chargeId);
        UUID operation = SetupFields.uuid(key);
        var amount = body.path("amountPaise");
        var reason = body.path("reason");
        if (!body.isObject() || body.size() != (amount.isMissingNode() ? 1 : 2) || !reason.isTextual()
                || reason.textValue().isBlank() || reason.textValue().length() > 255
                || reason.textValue().chars().anyMatch(Character::isISOControl)) throw SetupFields.invalid();
        Long requested = amount.isMissingNode() ? null : SetupFields.money(amount);
        if (requested != null && requested == 0) throw SetupFields.invalid();

        var approvalTime = OffsetDateTime.now(clock);
        var date = approvalTime.toLocalDate();
        var reviewer = access.lookup(fund, principal, date);
        boolean vice = "VICE_ADMIN".equals(reviewer.role());
        if (!"ADMIN".equals(reviewer.role()) && !vice) throw forbidden();
        UUID member = waivers.member(fund, charge);
        if (!reviewer.effectiveRoster().contains(member)) throw Problem.missing();
        if (reviewer.membershipId().equals(member)) throw forbidden();
        if (vice) access.requireAdminWaiverTarget(fund, member, principal, date, reviewer.rosterVersion());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(waivers.waive(fund, charge, member,
            UUID.fromString(principal.getSubject()), reviewer, operation, requested, reason.textValue().strip(), approvalTime));
    }

    private static Problem forbidden() {
        return new Problem(403, "FORBIDDEN", "Independent waiver authority required.");
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<PaymentController.Failure> problem(Problem error) {
        return ResponseEntity.status(error.status).cacheControl(CacheControl.noStore())
            .body(new PaymentController.Failure(error.code, error.getMessage(), UUID.randomUUID()));
    }

    @ExceptionHandler({IllegalArgumentException.class, DateTimeException.class, HttpMessageNotReadableException.class})
    ResponseEntity<PaymentController.Failure> invalid() {
        return problem(SetupFields.invalid());
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<PaymentController.Failure> unavailable() {
        return problem(Problem.unavailable());
    }
}
