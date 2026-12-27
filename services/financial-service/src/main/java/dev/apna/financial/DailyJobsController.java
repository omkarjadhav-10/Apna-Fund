package dev.apna.financial;

import static dev.apna.financial.SetupFields.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
class DailyJobsController {
    private final DailyJobs jobs;
    private final FundAccess access;
    private final Clock clock;

    DailyJobsController(DailyJobs jobs, FundAccess access, Clock clock) {
        this.jobs = jobs;
        this.access = access;
        this.clock = clock;
    }

    @PostMapping("/internal/v1/funds/{fundId}/daily-jobs/{businessDate}")
    DailyJobs.Receipt run(@PathVariable String fundId, @PathVariable String businessDate,
                         @RequestBody JsonNode request) {
        UUID fund = uuid(fundId);
        if (!businessDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || request.size() != 1) throw invalid();
        var date = LocalDate.parse(businessDate);
        var now = ZonedDateTime.now(clock).withZoneSameInstant(ZoneId.of("Asia/Kolkata"));
        if (date.getYear() < 1 || date.isAfter(now.toLocalDate())
                || (date.equals(now.toLocalDate()) && date.getDayOfMonth() == 1
                && now.toLocalTime().isBefore(LocalTime.of(0, 5)))) throw invalid();
        number(request, "rosterVersion", 1, Long.MAX_VALUE);
        long version = request.get("rosterVersion").longValue();
        // The scheduler is authenticated before lookup. Completed outcomes are immutable.
        var replay = jobs.completed(fund, date, version);
        if (replay != null) return replay;
        var snapshot = access.dailyRoster(fund, date);
        return jobs.run(fund, date, version, snapshot);
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<PaymentController.Failure> problem(Problem error) {
        return ResponseEntity.status(error.status)
            .body(new PaymentController.Failure(error.code, error.getMessage(), UUID.randomUUID()));
    }

    @ExceptionHandler({IllegalArgumentException.class, DateTimeException.class, ArithmeticException.class,
                       HttpMessageNotReadableException.class})
    ResponseEntity<PaymentController.Failure> invalidInput() {
        return problem(invalid());
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<PaymentController.Failure> unavailable() {
        return problem(Problem.unavailable());
    }
}
