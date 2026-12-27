package dev.apna.financial;

import static dev.apna.financial.SetupFields.uuid;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
class CatchUpController {
    private final FundAccess access;
    private final CatchUpQuotes quotes;
    private final Clock clock;

    CatchUpController(FundAccess access, CatchUpQuotes quotes, Clock clock) {
        this.access = access;
        this.quotes = quotes;
        this.clock = clock;
    }

    @GetMapping("/api/v1/funds/{fundId}/catch-up")
    ResponseEntity<CatchUpQuotes.Quote> quote(@PathVariable String fundId,
            @RequestParam MultiValueMap<String, String> query, @AuthenticationPrincipal Jwt principal) {
        var fund = uuid(fundId);
        if (!query.keySet().equals(Set.of("asOf")) || query.get("asOf").size() != 1) throw invalid();
        String raw = query.getFirst("asOf");
        if (!raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
        LocalDate asOf = LocalDate.parse(raw);
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Kolkata")));
        if (asOf.getYear() < 1 || asOf.isAfter(today)) throw invalid();

        var member = access.catchUpMembership(fund, principal);
        if (asOf.isBefore(member.joinedOn())) throw invalid();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(quotes.quote(fund, member, asOf));
    }

    private static Problem invalid() {
        return new Problem(422, "VALIDATION_FAILED", "Invalid catch-up date or request.");
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<PaymentController.Failure> problem(Problem error) {
        return ResponseEntity.status(error.status).cacheControl(CacheControl.noStore())
            .body(new PaymentController.Failure(error.code, error.getMessage(), java.util.UUID.randomUUID()));
    }

    @ExceptionHandler({IllegalArgumentException.class, DateTimeException.class})
    ResponseEntity<PaymentController.Failure> invalidInput() {
        return problem(invalid());
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<PaymentController.Failure> unavailable() {
        return problem(Problem.unavailable());
    }
}
