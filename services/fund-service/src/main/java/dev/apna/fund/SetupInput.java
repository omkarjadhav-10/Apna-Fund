package dev.apna.fund;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.DateTimeException;

final class SetupInput {
    static class Invalid extends RuntimeException {}

    static void validate(JsonNode body, LocalDate today) {
        try {
            String name = body.path("name").asText("").strip();
            require(body.size() == 4 && body.path("name").isTextual() && !name.isBlank()
                    && name.length() <= 100 && name.chars().noneMatch(Character::isISOControl));
            LocalDate start = LocalDate.parse(body.path("startDate").asText());
            require(start.getYear() >= 1 && !start.isAfter(today));
            var periods = body.path("contributionPeriods");
            require(periods.isArray() && !periods.isEmpty());
            YearMonth previous = null;
            for (var period : periods) {
                YearMonth month = YearMonth.parse(period.path("fromMonth").asText());
                require(period.size() == 2 && !month.isAfter(YearMonth.from(today))
                        && (previous == null ? month.equals(YearMonth.from(start)) : month.isAfter(previous)));
                require(paise(period.path("monthlyContributionPaise")) > 0);
                previous = month;
            }
            var rules = body.path("rules");
            require(rules.size() == 7);
            integer(rules.path("interestRateBps"), 0, Integer.MAX_VALUE);
            integer(rules.path("maxLoanMonths"), 1, Integer.MAX_VALUE);
            integer(rules.path("graceDays"), 0, Integer.MAX_VALUE);
            integer(rules.path("deadlineDay"), 1, 31);
            paise(rules.path("loanLimitPaise"));
            paise(rules.path("dailyPenaltyPaise"));
            var cap = rules.path("monthlyPenaltyCapPaise");
            if (!cap.isNull()) paise(cap);
        } catch (DateTimeException | NumberFormatException invalid) {
            throw new Invalid();
        }
    }

    private static long paise(JsonNode value) {
        require(value.isTextual() && value.textValue().matches("0|[1-9][0-9]{0,18}"));
        return Long.parseLong(value.textValue());
    }

    private static void integer(JsonNode value, int min, int max) {
        require(value.isIntegralNumber() && value.canConvertToInt()
                && value.intValue() >= min && value.intValue() <= max);
    }

    private static void require(boolean valid) {
        if (!valid) throw new Invalid();
    }
}
