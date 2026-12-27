package dev.apna.financial;

import static dev.apna.financial.SetupFields.invalid;
import static dev.apna.financial.SetupFields.uuid;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/funds/{fundId}/ledger/{entryId}/reverse")
class PaymentReversalController {
    private final FundAccess access;
    private final PaymentReversals reversals;
    private final Clock clock;

    PaymentReversalController(FundAccess access, PaymentReversals reversals, Clock clock) {
        this.access = access;
        this.reversals = reversals;
        this.clock = clock;
    }

    @PostMapping
    ResponseEntity<PaymentReversals.Receipt> reverse(@AuthenticationPrincipal Jwt principal,
            @PathVariable String fundId, @PathVariable String entryId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode body) {
        var reason = body.path("reason").textValue();
        if (!body.isObject() || body.size() != 1 || reason == null || reason.isBlank() || reason.length() > 255
                || reason.chars().anyMatch(Character::isISOControl)) throw invalid();
        return decide(principal, fundId, entryId, key, reason.strip());
    }

    @PostMapping("/confirm")
    ResponseEntity<PaymentReversals.Receipt> confirm(@AuthenticationPrincipal Jwt principal,
            @PathVariable String fundId, @PathVariable String entryId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        if (body != null && body.length > 0) throw invalid();
        return decide(principal, fundId, entryId, key, null);
    }

    private ResponseEntity<PaymentReversals.Receipt> decide(Jwt principal, String fundId, String entryId,
                                                            String key, String reason) {
        UUID fund = uuid(fundId), entry = uuid(entryId), operation = uuid(key);
        var today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Kolkata")));
        var reviewer = access.lookup(fund, principal, today);
        var receipt = reversals.decide(fund, entry, UUID.fromString(principal.getSubject()), reviewer,
            operation, reason, today);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<PaymentController.Failure> failure(Problem error) {
        return ResponseEntity.status(error.status).cacheControl(CacheControl.noStore())
            .body(new PaymentController.Failure(error.code, error.getMessage(), UUID.randomUUID()));
    }

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
    ResponseEntity<PaymentController.Failure> invalidInput() {
        return failure(invalid());
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<PaymentController.Failure> unavailable() {
        return failure(Problem.unavailable());
    }
}
