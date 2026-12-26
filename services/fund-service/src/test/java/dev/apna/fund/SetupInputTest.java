package dev.apna.fund;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SetupInputTest {
    private final LocalDate today = LocalDate.of(2026, 12, 10);

    private ObjectNode example() throws Exception {
        return (ObjectNode) new ObjectMapper().readTree(Path.of("../../contracts/setup-v1.json").toFile());
    }

    @Test
    void preservesRealDateAndContiguousHistory() throws Exception {
        var request = example();
        SetupInput.validate(request, today);
        ((ObjectNode) request.get("contributionPeriods").get(0)).put("fromMonth", "2026-02");
        assertThatThrownBy(() -> SetupInput.validate(request, today)).isInstanceOf(SetupInput.Invalid.class);
    }

    @Test
    void rejectsInvalidMoneyOrAClientSuppliedRole() throws Exception {
        for (String value : new String[]{"1.2", "-1", "9223372036854775808", "00"}) {
            var request = example();
            ((ObjectNode) request.get("rules")).put("loanLimitPaise", value);
            assertThatThrownBy(() -> SetupInput.validate(request, today)).isInstanceOf(SetupInput.Invalid.class);
        }
        assertThatThrownBy(() -> SetupInput.validate(example().put("role", "ADMIN"), today))
                .isInstanceOf(SetupInput.Invalid.class);
    }
}
