package dev.apna.financial;

import static dev.apna.financial.SetupFields.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.Set;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;

@RestController
class BootstrapController {
    private final FundAccess access;
    private final BootstrapService service;
    private final JwtDecoder decoder;
    private final Clock clock;

    BootstrapController(FundAccess access, BootstrapService service, JwtDecoder decoder, Clock clock) {
        this.access = access;
        this.service = service;
        this.decoder = decoder;
        this.clock = clock;
    }

    @PostMapping("/internal/v1/funds/{fundId}/bootstrap")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode bootstrap(@PathVariable String fundId,
            @RequestHeader(value = "X-Actor-Token", required = false) String delegated,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        Jwt actor;
        try {
            if (delegated == null || delegated.isBlank()) throw new JwtException("Missing delegation");
            actor = decoder.decode(delegated);
        } catch (JwtException invalid) {
            throw new Problem(401, "UNAUTHENTICATED", "Authentication required.");
        }
        UUID fund = uuid(fundId), operation = uuid(key);
        UUID subject = uuid(actor.getSubject());
        if (!subject.equals(uuid(body.path("actorId").textValue())))
            throw new Problem(403, "FORBIDDEN", "Invalid delegation.");
        LocalDate today = LocalDate.now(clock);
        number(body, "rosterVersion", 1, Long.MAX_VALUE);
        boolean importSaved = body.size() == 2;
        if (!importSaved) validate(body, today);
        var admin = access.setupAdmin(fund, actor, today);
        if (importSaved) {
            var saved = access.savedSetup(fund, actor);
            ObjectNode effective = body.deepCopy();
            for (String field : Set.of("startDate", "contributionPeriods", "rules")) {
                if (!saved.hasNonNull(field)) throw Problem.unavailable();
                effective.set(field, saved.get(field));
            }
            validate(effective, today);
            body = effective;
        }
        return service.bootstrap(fund, subject, operation, body, admin);
    }

    @GetMapping("/api/v1/funds/{fundId}/opening-balances")
    ResponseEntity<JsonNode> progress(@PathVariable String fundId, @AuthenticationPrincipal Jwt actor) {
        UUID fund = uuid(fundId);
        var admin = access.setupAdmin(fund, actor, LocalDate.now(clock));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.progress(fund, admin));
    }

    @PostMapping("/api/v1/funds/{fundId}/opening-balances")
    JsonNode enter(@PathVariable String fundId, @AuthenticationPrincipal Jwt actor,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        UUID fund = uuid(fundId), operation = uuid(key);
        LocalDate today = LocalDate.now(clock);
        var admin = access.setupAdmin(fund, actor, today);
        var entry = OpeningEntry.parse(body, today);
        return service.enter(fund, uuid(actor.getSubject()), operation, body, admin, entry);
    }

    @GetMapping("/api/v1/funds/{fundId}/opening-balances/{id}")
    JsonNode review(@PathVariable String fundId, @PathVariable String id, @AuthenticationPrincipal Jwt actor) {
        UUID fund = uuid(fundId), batch = uuid(id);
        var member = access.setupMember(fund, actor, LocalDate.now(clock));
        return service.review(fund, batch, member);
    }

    @PostMapping("/api/v1/funds/{fundId}/opening-balances/{id}/confirm")
    JsonNode confirm(@PathVariable String fundId, @PathVariable String id,
            @AuthenticationPrincipal Jwt actor,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        UUID fund = uuid(fundId), batch = uuid(id), operation = uuid(key);
        if (body.size() != 2) throw invalid();
        number(body, "batchVersion", 1, Long.MAX_VALUE);
        number(body, "rosterVersion", 1, Long.MAX_VALUE);
        var member = access.setupMember(fund, actor, LocalDate.now(clock));
        return service.confirm(fund, batch, uuid(actor.getSubject()), operation, body, member);
    }

    @PostMapping("/api/v1/funds/{fundId}/opening-balances/{id}/seal")
    JsonNode seal(@PathVariable String fundId, @PathVariable String id,
            @AuthenticationPrincipal Jwt actor,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        UUID fund = uuid(fundId), batch = uuid(id), operation = uuid(key);
        if (body.size() != 2) throw invalid();
        number(body, "batchVersion", 1, Long.MAX_VALUE);
        number(body, "rosterVersion", 1, Long.MAX_VALUE);
        var admin = access.setupAdmin(fund, actor, LocalDate.now(clock));
        return service.seal(fund, batch, uuid(actor.getSubject()), operation, body, admin);
    }

    @GetMapping("/internal/v1/funds/{fundId}/opening-seals/{sealId}")
    ResponseEntity<JsonNode> verify(@PathVariable String fundId, @PathVariable String sealId,
            @RequestParam MultiValueMap<String, String> query) {
        BootstrapService.ExpectedOpening expected = null;
        if (!query.isEmpty()) {
            if (!query.keySet().equals(Set.of("openingBatchId", "batchVersion", "rosterVersion"))
                    || query.values().stream().anyMatch(values -> values.size() != 1)) throw invalid();
            expected = new BootstrapService.ExpectedOpening(uuid(query.getFirst("openingBatchId")),
                version(query.getFirst("batchVersion")), version(query.getFirst("rosterVersion")));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(service.verify(uuid(fundId), uuid(sealId), expected));
    }

    private static long version(String value) {
        if (!value.matches("[1-9][0-9]{0,18}")) throw invalid();
        return Long.parseLong(value);
    }

    private static void validate(JsonNode body, LocalDate today) {
        LocalDate start = LocalDate.parse(body.path("startDate").asText());
        var periods = body.path("contributionPeriods");
        if (body.size() != 5 || start.isAfter(today) || start.getYear() < 1
                || !periods.isArray() || periods.isEmpty()) throw invalid();
        YearMonth previous = null;
        for (var period : periods) {
            YearMonth month = YearMonth.parse(period.path("fromMonth").asText());
            if (period.size() != 2 || month.isAfter(YearMonth.from(today))
                    || (previous == null ? !month.equals(YearMonth.from(start)) : !month.isAfter(previous)))
                throw invalid();
            if (money(period.path("monthlyContributionPaise")) == 0) throw invalid();
            previous = month;
        }
        var rules = body.path("rules");
        if (rules.size() != 7) throw invalid();
        number(rules, "interestRateBps", 0, Integer.MAX_VALUE);
        number(rules, "maxLoanMonths", 1, Integer.MAX_VALUE);
        number(rules, "deadlineDay", 1, 31);
        number(rules, "graceDays", 0, Integer.MAX_VALUE);
        money(rules.path("loanLimitPaise"));
        money(rules.path("dailyPenaltyPaise"));
        if (!rules.path("monthlyPenaltyCapPaise").isNull()) money(rules.path("monthlyPenaltyCapPaise"));
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<PaymentController.Failure> problem(Problem error) {
        return ResponseEntity.status(error.status)
            .body(new PaymentController.Failure(error.code, error.getMessage(), UUID.randomUUID()));
    }

    @ExceptionHandler({IllegalArgumentException.class, ArithmeticException.class, DateTimeException.class, HttpMessageNotReadableException.class})
    ResponseEntity<PaymentController.Failure> badInput() {
        return problem(invalid());
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<PaymentController.Failure> unavailable() {
        return problem(Problem.unavailable());
    }
}
