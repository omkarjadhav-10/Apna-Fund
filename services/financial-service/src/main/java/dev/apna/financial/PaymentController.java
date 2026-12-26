package dev.apna.financial;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.time.Clock;
import java.time.LocalDate;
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

    PaymentController(Clock clock, FundAccess access, Submissions submissions) {
        this.clock = clock;
        this.access = access;
        this.submissions = submissions;
    }

    @PostMapping("/api/v1/funds/{fundId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    Submissions.Result submit(Principal principal, @PathVariable String fundId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        if (principal == null) throw new Problem(401, "UNAUTHORIZED", "Authentication required.");
        UUID actor = uuid(principal.getName());
        UUID fund = uuid(fundId);
        UUID operation = uuid(key);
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
        UUID membership = access.payer(fund, actor, paidOn);
        return submissions.record(fund, actor, membership, operation, paise, reference, paidOn);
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
