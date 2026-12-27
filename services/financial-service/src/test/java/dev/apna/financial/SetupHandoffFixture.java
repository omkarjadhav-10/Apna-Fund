package dev.apna.financial;

import static dev.apna.financial.SubmissionTest.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** B1-O6. Fund creation, draft retrieval and Setup or Live access can run against the packaged service. */
final class SetupHandoffFixture implements AutoCloseable {
    final JsonNode setup;
    final UUID id;
    final UUID membership;
    private final HttpContext access;
    private final HttpContext drafts;
    volatile int roster = 1;
    private volatile boolean live;

    SetupHandoffFixture() throws Exception {
        setup = JSON.readTree(ROOT.resolve("contracts/setup-v1.json").toFile());
        if (liveFund == null) {
            id = UUID.randomUUID();
            membership = UUID.randomUUID();
        } else {
            UUID key = UUID.randomUUID();
            var created = liveFund.createSetup(ADMIN, key, setup);
            assertThat(liveFund.createSetup(ADMIN, key, setup)).isEqualTo(created);
            assertThat(created.get("setup")).isEqualTo(setup);
            id = UUID.fromString(created.get("id").asText());
            membership = liveFund.setupAdmin(id, UUID.fromString(value("adminId")));
        }
        drafts = fund.createContext("/api/v1/funds", this::list);
        access = fund.createContext("/internal/v1/funds/" + id + "/access", this::access);
    }

    private void list(HttpExchange exchange) throws IOException {
        if (!"includeSetup=true".equals(exchange.getRequestURI().getQuery())
                || !("Bearer " + ADMIN).equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || exchange.getRequestHeaders().containsKey("X-Actor-Token")) {
            respond(exchange, 401, Map.of());
        } else if (liveFund != null) {
            liveFund.forward(exchange);
        } else {
            respond(exchange, 200, Map.of("items", List.of(
                Map.of("id", value("fundId"), "role", "ADMIN", "name", "Existing Live fund"),
                Map.of("id", id, "role", "ADMIN", "name", setup.get("name"), "setup", setup))));
        }
    }

    private void access(HttpExchange exchange) throws IOException {
        // Use the real provider unless the test is injecting a newer Setup roster.
        if (liveFund != null && (live || roster == 1)) {
            liveFund.forward(exchange);
            return;
        }
        var headers = exchange.getRequestHeaders();
        if (!("Bearer " + SERVICE).equals(headers.getFirst("Authorization"))
                || !ADMIN.equals(headers.getFirst("X-Actor-Token"))
                || !("actorId=" + value("adminId") + "&on=2026-12-11").equals(exchange.getRequestURI().getQuery())) {
            respond(exchange, 404, Map.of());
            return;
        }
        respond(exchange, 200, Map.of("membershipId", membership, "role", "ADMIN", "status", "ACTIVE",
            "fundStatus", live ? "LIVE" : "SETUP", "rosterVersion", roster, "effectiveRoster", List.of(membership)));
    }

    private static void respond(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    void simulateLive(JsonNode verified) throws Exception {
        assertThat(verified.get("fundId").asText()).isEqualTo(id.toString());
        assertThat(verified.get("rosterVersion").intValue()).isEqualTo(roster);
        if (liveFund != null) liveFund.simulateLive(id, roster);
        live = true;
    }

    @Override public void close() {
        fund.removeContext(access);
        fund.removeContext(drafts);
    }
}
