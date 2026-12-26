package dev.apna.financial;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

final class SetupFields {
    private SetupFields() {}

    static void number(JsonNode parent, String field, long min, long max) {
        var n = parent.path(field);
        if (!n.isIntegralNumber() || !n.canConvertToLong() || n.longValue() < min || n.longValue() > max)
            throw invalid();
    }

    static long money(JsonNode value) {
        if (!value.isTextual() || !value.textValue().matches("0|[1-9][0-9]{0,18}")) throw invalid();
        return Long.parseLong(value.textValue());
    }

    static UUID uuid(String raw) {
        if (raw == null || !UUID.fromString(raw).toString().equalsIgnoreCase(raw)) throw invalid();
        return UUID.fromString(raw);
    }

    static Problem invalid() {
        return new Problem(422, "VALIDATION_FAILED", "Invalid setup data.");
    }
}
